// Android translation for OpenAI-compatible Chat Completions providers.
// Upstream Codex remains responsible for dispatching function calls and
// appending function results to the conversation.
use crate::common::{ResponseEvent, ResponseStream};
use crate::error::ApiError;
use codex_client::StreamResponse;
use codex_protocol::models::{ContentItem, ResponseItem};
use codex_protocol::protocol::TokenUsage;
use eventsource_stream::Eventsource;
use futures::StreamExt;
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::time::Duration;
use tokio::sync::mpsc;

fn error(message: &str) -> ApiError {
    ApiError::Stream(message.to_owned())
}

// Provider errors may contain prompts or API keys. Map to fixed diagnostics, never echo raw data.
fn provider_stream_error(value: &Value) -> ApiError {
    let detail = value.to_string().to_ascii_lowercase();
    let matches = |terms: &[&str]| terms.iter().any(|term| detail.contains(*term));
    let message = if matches(&["rate_limit", "rate limit", "too many requests", "429"]) {
        "Provider rate limit (429) during stream"
    } else if matches(&["quota", "billing", "credit", "402"]) {
        "Provider quota or billing limit during stream"
    } else if matches(&["tool_use", "tool_call", "function call", "failed_generation"]) {
        "Provider rejected tool generation; try lower reasoning or another model"
    } else if matches(&["context_length", "context window", "too many tokens", "request too large"]) {
        "Provider context limit; reduce input or output"
    } else if matches(&["overload", "unavailable", "503"]) {
        "Provider unavailable (503) during stream"
    } else if matches(&["authentication", "invalid_api_key", "401"]) {
        "Provider authentication rejected (401)"
    } else {
        "Provider rejected the stream (unclassified error)"
    };
    error(message)
}

fn value_str(value: &Value) -> &str {
    value.as_str().unwrap_or_default()
}

fn text_parts(parts: &Value) -> Result<String, ApiError> {
    if let Some(text) = parts.as_str() {
        return Ok(text.to_owned());
    }
    parts.as_array().ok_or_else(|| error("Invalid Codex message content"))?
        .iter()
        .map(|part| part["text"].as_str().ok_or_else(|| error("Chat adapter accepts text content")))
        .collect::<Result<Vec<_>, _>>()
        .map(|parts| parts.join("\n"))
}

pub(super) fn request(body: &Value, token_parameter: &str, report_usage: bool) -> Result<Value, ApiError> {
    let mut messages = Vec::new();
    if let Some(instructions) = body["instructions"].as_str().filter(|text| !text.is_empty()) {
        messages.push(json!({"role":"system","content":instructions}));
    }
    let items = body["input"].as_array().ok_or_else(|| error("Missing Codex conversation input"))?;
    for item in items {
        match value_str(&item["type"]) {
            "message" => {
                let role = match value_str(&item["role"]) {
                    "developer" => "system",
                    role @ ("user" | "assistant" | "system") => role,
                    _ => return Err(error("Unsupported Chat Completions message role")),
                };
                messages.push(json!({"role":role,"content":text_parts(&item["content"])?}));
            }
            "function_call" => {
                let call = json!({
                    "id":item["call_id"],"type":"function",
                    "function":{"name":item["name"],"arguments":item["arguments"]}
                });
                if let Some(calls) = messages.last_mut().filter(|last| last.get("role").and_then(Value::as_str) == Some("assistant"))
                    .and_then(|last| last.get_mut("tool_calls")).and_then(Value::as_array_mut) {
                    calls.push(call);
                } else {
                    messages.push(json!({"role":"assistant","content":null,"tool_calls":[call]}));
                }
            }
            "function_call_output" => messages.push(json!({
                "role":"tool","tool_call_id":item["call_id"],"content":text_parts(&item["output"])?
            })),
            "reasoning" | "ghost_snapshot" => {}
            _ => return Err(error("Unsupported Codex history item for Chat Completions")),
        }
    }
    let messages = complete_tool_exchanges(messages);
    let mut translated = json!({"model":body["model"],"messages":messages,"stream":true});
    translated[token_parameter] = body["max_output_tokens"].clone();
    if report_usage {
        translated["stream_options"] = json!({"include_usage":true});
    }
    if let Some(effort) = std::env::var("ERNEYS_CHAT_REASONING").ok().filter(|value| !value.is_empty()) {
        translated["reasoning_effort"] = json!(effort);
    }
    if let Some(temperature) = std::env::var("ERNEYS_CHAT_TEMPERATURE").ok().and_then(|value| value.parse::<f64>().ok()) {
        translated["temperature"] = json!(temperature);
    }
    let tools = body["tools"].as_array().map(Vec::as_slice).unwrap_or_default();
    if !tools.is_empty() {
        let mut mapped = Vec::with_capacity(tools.len());
        for tool in tools {
            if tool["type"] != "function" {
                return Err(error("Chat adapter only supports function tools"));
            }
            mapped.push(json!({
                "type":"function",
                "function":{"name":tool["name"],"description":tool["description"],"parameters":tool["parameters"]}
            }));
        }
        translated["tools"] = json!(mapped);
        translated["tool_choice"] = json!("auto");
    }
    Ok(translated)
}

// Rollouts may end between a function call and its result (cancellation or
// provider errors). Keep valid pairs in call order and mark interrupted calls.
fn complete_tool_exchanges(messages: Vec<Value>) -> Vec<Value> {
    let mut input = messages.into_iter().peekable();
    let mut output = Vec::new();
    let mut seen = HashSet::new();
    while let Some(mut message) = input.next() {
        if message["role"] == "tool" {
            // A tool result with no adjacent assistant call is not valid on the wire.
            continue;
        }
        let Some(calls) = message.get_mut("tool_calls").and_then(Value::as_array_mut) else {
            output.push(message);
            continue;
        };
        calls.retain(|call| call["id"].as_str().is_some_and(|id| !id.is_empty() && seen.insert(id.to_owned())));
        let ids = calls.iter().filter_map(|call| call["id"].as_str().map(str::to_owned)).collect::<Vec<_>>();
        if !ids.is_empty() {
            output.push(message);
        }
        let mut results = HashMap::new();
        while input.peek().is_some_and(|next| next["role"] == "tool") {
            let result = input.next().expect("peeked tool result");
            if let Some(id) = result["tool_call_id"].as_str() {
                results.entry(id.to_owned()).or_insert(result);
            }
        }
        for id in ids {
            output.push(results.remove(&id).unwrap_or_else(|| json!({
                "role": "tool", "tool_call_id": id,
                "content": "{\"success\":false,\"error\":\"Previous tool call was interrupted before a result was recorded. Reinspect the workspace before retrying.\"}"
            })));
        }
    }
    output
}

pub(super) fn messages_request(body: &Value) -> Result<Value, ApiError> {
    let chat = request(body, "max_tokens", false)?;
    let mut system = Vec::new();
    let mut messages: Vec<Value> = Vec::new();
    for message in chat["messages"].as_array().into_iter().flatten() {
        let role = value_str(&message["role"]);
        if role == "system" {
            system.push(value_str(&message["content"]));
            continue;
        }
        let mut blocks = Vec::new();
        if role == "tool" {
            blocks.push(json!({
                "type":"tool_result","tool_use_id":message["tool_call_id"],"content":message["content"]
            }));
        } else {
            if let Some(text) = message["content"].as_str().filter(|text| !text.is_empty()) {
                blocks.push(json!({"type":"text","text":text}));
            }
            for call in message["tool_calls"].as_array().into_iter().flatten() {
                let arguments: Value = serde_json::from_str(value_str(&call["function"]["arguments"]))
                    .map_err(|_| error("Invalid Anthropic tool arguments"))?;
                blocks.push(json!({
                    "type":"tool_use","id":call["id"],
                    "name":call["function"]["name"],"input":arguments
                }));
            }
        }
        if blocks.is_empty() {
            continue;
        }
        let role = if role == "assistant" { "assistant" } else { "user" };
        if let Some(previous) = messages.last_mut().filter(|previous| previous["role"] == role) {
            previous["content"].as_array_mut()
                .ok_or_else(|| error("Invalid Anthropic conversation state"))?.extend(blocks);
        } else {
            messages.push(json!({"role":role,"content":blocks}));
        }
    }
    let mut target = json!({
        "model":chat["model"],"max_tokens":chat["max_tokens"],"messages":messages,"stream":true
    });
    if !system.is_empty() {
        target["system"] = json!(system.join("\n\n"));
    }
    if !chat["temperature"].is_null() {
        target["temperature"] = chat["temperature"].clone();
    }
    if let Some(tools) = chat["tools"].as_array() {
        target["tools"] = json!(tools.iter().map(|tool| {
            let definition = &tool["function"];
            json!({"name":definition["name"],"description":definition["description"],"input_schema":definition["parameters"]})
        }).collect::<Vec<_>>());
    }
    Ok(target)
}

#[derive(Default)]
struct Call {
    id: String,
    name: String,
    arguments: String,
}

#[derive(Default)]
struct Accumulator {
    calls: BTreeMap<u64, Call>,
    response_id: String,
    text: String,
    usage: Option<TokenUsage>,
    finished: bool,
    messages_cache_writes: i64,
}

impl Accumulator {
    fn message(&self) -> ResponseItem {
        ResponseItem::Message {
            id: Some(format!("{}_message", self.response_id)),
            role: "assistant".to_owned(),
            content: vec![ContentItem::OutputText { text: self.text.clone() }],
            end_turn: None,
            phase: None,
        }
    }

    fn push(&mut self, payload: &str) -> Result<Vec<ResponseEvent>, ApiError> {
        if payload.len() > 2_000_000 {
            return Err(error("Chat event exceeds the Android size limit"));
        }
        let event: Value = serde_json::from_str(payload).map_err(|_| error("Invalid Chat Completions stream"))?;
        if let Some(failure) = event.get("error").filter(|v| !v.is_null()) {
            return Err(provider_stream_error(failure));
        }
        if self.response_id.is_empty() {
            self.response_id = value_str(&event["id"]).to_owned();
        }
        if !event["usage"].is_null() {
            let counts = &event["usage"];
            let number = |value: &Value| value.as_i64().unwrap_or_default().max(0);
            self.usage = Some(TokenUsage {
                input_tokens: number(&counts["prompt_tokens"]),
                output_tokens: number(&counts["completion_tokens"]),
                cached_input_tokens: counts["prompt_tokens_details"]["cached_tokens"].as_i64()
                    .or_else(|| counts["prompt_cache_hit_tokens"].as_i64()).unwrap_or_default().max(0),
                reasoning_output_tokens: number(&counts["completion_tokens_details"]["reasoning_tokens"]),
                total_tokens: number(&counts["total_tokens"]),
            });
        }
        let mut events = Vec::new();
        let choice = &event["choices"][0];
        if let Some(finish) = choice["finish_reason"].as_str() {
            if !matches!(finish, "stop" | "tool_calls") {
                return Err(error("Chat Completions ended before completing its response"));
            }
            self.finished = true;
        }
        let delta = &choice["delta"];
        if let Some(text) = delta["content"].as_str().filter(|text| !text.is_empty()) {
            if self.text.is_empty() {
                events.push(ResponseEvent::OutputItemAdded(self.message()));
            }
            self.text.push_str(text);
            if self.text.len() > 1_000_000 {
                return Err(error("Chat response exceeds the Android size limit"));
            }
            events.push(ResponseEvent::OutputTextDelta(text.to_owned()));
        }
        if let Some(tools) = delta["tool_calls"].as_array() {
            for tool in tools {
                let index = tool["index"].as_u64().filter(|index| *index < 12)
                    .ok_or_else(|| error("Invalid Chat Completions tool call index"))?;
                let call = self.calls.entry(index).or_default();
                if let Some(id) = tool["id"].as_str() {
                    if !call.id.is_empty() && call.id != id {
                        return Err(error("Chat Completions changed a tool call ID"));
                    }
                    call.id = id.to_owned();
                }
                let function = &tool["function"];
                call.name.push_str(value_str(&function["name"]));
                call.arguments.push_str(value_str(&function["arguments"]));
                if call.name.len() > 100 || call.id.len() > 200 || call.arguments.len() > 70_000 {
                    return Err(error("Chat tool call exceeds the Android size limit"));
                }
            }
        }
        Ok(events)
    }

    fn push_messages(&mut self, payload: &str) -> Result<Vec<ResponseEvent>, ApiError> {
        if payload.len() > 2_000_000 {
            return Err(error("Messages event exceeds the Android size limit"));
        }
        let event: Value = serde_json::from_str(payload).map_err(|_| error("Invalid Messages event"))?;
        match value_str(&event["type"]) {
            "error" => return Err(provider_stream_error(&event["error"])),
            "message_start" => {
                self.response_id = value_str(&event["message"]["id"]).to_owned();
                let usage = &event["message"]["usage"];
                self.messages_cache_writes = usage["cache_creation_input_tokens"].as_i64().unwrap_or_default();
                let cached = usage["cache_read_input_tokens"].as_i64().unwrap_or_default();
                let input = usage["input_tokens"].as_i64().unwrap_or_default() + cached + self.messages_cache_writes;
                let output = usage["output_tokens"].as_i64().unwrap_or_default();
                self.usage = Some(TokenUsage { input_tokens: input, cached_input_tokens: cached,
                    output_tokens: output, reasoning_output_tokens: 0, total_tokens: input + output });
            }
            "content_block_start" if event["content_block"]["type"] == "tool_use" => {
                let index = event["index"].as_u64().filter(|index| *index < 32)
                    .ok_or_else(|| error("Invalid Messages tool call index"))?;
                let tool = &event["content_block"];
                self.calls.insert(index, Call { id: value_str(&tool["id"]).to_owned(),
                    name: value_str(&tool["name"]).to_owned(), arguments: String::new() });
            }
            "content_block_delta" if event["delta"]["type"] == "input_json_delta" => {
                let index = event["index"].as_u64().ok_or_else(|| error("Missing Messages tool call index"))?;
                let call = self.calls.get_mut(&index).ok_or_else(|| error("Messages tool delta has no tool call"))?;
                call.arguments.push_str(value_str(&event["delta"]["partial_json"]));
                if call.arguments.len() > 70_000 {
                    return Err(error("Messages tool arguments exceed the Android size limit"));
                }
            }
            "content_block_delta" if event["delta"]["type"] == "text_delta" => {
                // Reuse the same text event normalization and size limits.
                return self.push(&json!({"choices":[{"delta":{"content":event["delta"]["text"]}}]}).to_string());
            }
            "content_block_stop" => {
                if let Some(call) = event["index"].as_u64().and_then(|index| self.calls.get_mut(&index)) {
                    if call.arguments.is_empty() {
                        call.arguments = "{}".to_owned();
                    }
                }
            }
            "message_delta" => {
                if let Some(reason) = event["delta"]["stop_reason"].as_str() {
                    if !matches!(reason, "end_turn" | "tool_use" | "stop_sequence") {
                        return Err(error("Messages ended before completing its response"));
                    }
                    self.finished = true;
                }
                if let Some(usage) = self.usage.as_mut() {
                    if let Some(output) = event["usage"]["output_tokens"].as_i64() {
                        usage.output_tokens = output;
                    }
                    if let Some(cached) = event["usage"]["cache_read_input_tokens"].as_i64() {
                        usage.cached_input_tokens = cached;
                    }
                    if let Some(writes) = event["usage"]["cache_creation_input_tokens"].as_i64() {
                        self.messages_cache_writes = writes;
                    }
                    if let Some(input) = event["usage"]["input_tokens"].as_i64() {
                        usage.input_tokens = input + usage.cached_input_tokens + self.messages_cache_writes;
                    }
                    usage.total_tokens = usage.input_tokens + usage.output_tokens;
                }
            }
            _ => {}
        }
        Ok(Vec::new())
    }

    fn finish(self) -> Result<Vec<ResponseEvent>, ApiError> {
        if !self.finished || self.response_id.is_empty() {
            return Err(error("Chat stream closed before a complete response"));
        }
        let mut events = Vec::new();
        if !self.text.is_empty() {
            events.push(ResponseEvent::OutputItemDone(self.message()));
        }
        for call in self.calls.into_values() {
            if call.id.is_empty() || call.name.is_empty() || call.id.len() > 200 || call.name.len() > 100 ||
                !serde_json::from_str::<Value>(&call.arguments).is_ok_and(|args| args.is_object()) {
                return Err(error("Invalid Chat Completions function call"));
            }
            events.push(ResponseEvent::OutputItemDone(ResponseItem::FunctionCall {
                id: Some(call.id.clone()), call_id: call.id, namespace: None,
                name: call.name, arguments: call.arguments,
            }));
        }
        events.push(ResponseEvent::Completed { response_id: self.response_id, token_usage: self.usage });
        Ok(events)
    }
}

pub(super) fn stream(response: StreamResponse, idle: Duration, messages: bool) -> ResponseStream {
    let (tx, rx_event) = mpsc::channel(32);
    tokio::spawn(async move {
        let result = async {
            let mut data = response.bytes.eventsource();
            let mut state = Accumulator::default();
            if tx.send(Ok(ResponseEvent::Created)).await.is_err() { return Ok(()); }
            loop {
                let next = tokio::select! {
                    _ = tx.closed() => return Ok(()),
                    next = tokio::time::timeout(idle, data.next()) => next,
                };
                let Some(event) = next.map_err(|_| error("Chat stream timed out"))? else { break; };
                let event = event.map_err(|_| error("Chat stream transport failed"))?;
                if event.data == "[DONE]" { break; }
                let normalized = if messages { state.push_messages(&event.data) } else { state.push(&event.data) }?;
                for event in normalized {
                    if tx.send(Ok(event)).await.is_err() { return Ok(()); }
                }
            }
            for event in state.finish()? {
                if tx.send(Ok(event)).await.is_err() { return Ok(()); }
            }
            Ok::<(), ApiError>(())
        }.await;
        if let Err(failure) = result {
            let _ = tx.send(Err(failure)).await;
        }
    });
    ResponseStream { rx_event }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chat_usage_preserves_total_input_with_alternate_cache_field() {
        let mut state = Accumulator::default();
        state.push(&json!({"id":"fixture","choices":[],"usage":{
            "prompt_tokens":100,"completion_tokens":20,"total_tokens":120,"prompt_cache_hit_tokens":60
        }}).to_string()).unwrap();
        let usage = state.usage.unwrap();
        assert_eq!(usage.input_tokens, 100);
        assert_eq!(usage.cached_input_tokens, 60);
        assert_eq!(usage.total_tokens, 120);
        let mut state = Accumulator::default();
        state.push(&json!({"id":"fixture","choices":[],"usage":{
            "prompt_tokens":100,"completion_tokens":20,"total_tokens":120,
            "prompt_tokens_details":{"cached_tokens":0},"prompt_cache_hit_tokens":60
        }}).to_string()).unwrap();
        assert_eq!(state.usage.unwrap().cached_input_tokens, 0);
    }

    #[test]
    fn stream_error_categories_do_not_echo_provider_payloads() {
        let diagnostic = provider_stream_error(&json!({"code":"tool_use_failed","message":"secret-fixture"})).to_string();
        assert!(diagnostic.contains("tool generation"));
        assert!(!diagnostic.contains("secret-fixture"));
        assert!(provider_stream_error(&json!({"code":"rate_limit_exceeded"})).to_string().contains("429"));
    }

    #[test]
    fn complete_outbound_history_preserves_roles_and_order_across_rounds() {
        let mut input = vec![json!({"type":"message","role":"user","content":[{"text":"Inspect"}]})];
        let call = |id: &str| json!({"type":"function_call","call_id":id,"name":"read_file","arguments":"{}"});
        let result = |id: &str| json!({"type":"function_call_output","call_id":id,"output":"content"});
        let user = json!({"role":"user","content":"Inspect"});
        let system = json!({"role":"system","content":"Work"});
        let wire_call = |id: &str| json!({"id":id,"type":"function","function":{"name":"read_file","arguments":"{}"}});
        let wire_result = |id: &str| json!({"role":"tool","tool_call_id":id,"content":"content"});
        let make = |input: &[Value]| request(&json!({"model":"fixture","instructions":"Work","input":input,
            "max_output_tokens":256,"tools":[]}), "max_tokens", false).unwrap()["messages"].clone();
        assert_eq!(make(&input), json!([system, user]));
        input.extend([call("a"), call("b"), result("b"), result("a")]);
        let group = json!({"role":"assistant","content":null,"tool_calls":[wire_call("a"),wire_call("b")]});
        assert_eq!(make(&input), json!([system,user,group,wire_result("a"),wire_result("b")]));
        input.extend([result("orphan"), call("c"), result("c")]);
        assert_eq!(make(&input), json!([system,user,group,wire_result("a"),wire_result("b"),
            {"role":"assistant","content":null,"tool_calls":[wire_call("c")]},wire_result("c")]));
        input.push(call("interrupted"));
        let restored = make(&input);
        assert_eq!(restored.as_array().unwrap().last().unwrap()["tool_call_id"], "interrupted");
        assert!(restored.as_array().unwrap().iter().all(|message|
            message["role"] == "assistant" || message.get("tool_calls").is_none()));
    }

    #[test]
    fn translates_tool_chain_and_pricing_fields() {
        let body = json!({
            "model":"test","max_output_tokens":100,"instructions":"Test",
            "input":[
                {"type":"message","role":"user","content":[{"type":"input_text","text":"Read a file"}]},
                {"type":"function_call","call_id":"call_1","name":"read_file","arguments":"{}"},
                {"type":"function_call_output","call_id":"call_1","output":[{"type":"input_text","text":"contents"}]}
            ],
            "tools":[{"type":"function","name":"read_file","description":"Read file","parameters":{"type":"object"}}]
        });
        let result = request(&body, "max_tokens", true).unwrap();
        assert_eq!(result["messages"][2]["tool_calls"][0]["id"], "call_1");
        assert_eq!(result["messages"][3]["tool_call_id"], "call_1");
        assert_eq!(result["messages"][3]["content"], "contents");
        assert_eq!(result["max_tokens"], 100);
        assert_eq!(result["stream_options"]["include_usage"], true);
    }

    #[test]
    fn maps_messages_tools_and_streamed_results() {
        let body = json!({
            "model":"test","max_output_tokens":100,"instructions":"Test",
            "input":[
                {"type":"message","role":"user","content":[{"type":"input_text","text":"Read"}]},
                {"type":"function_call","call_id":"toolu_1","name":"read_file","arguments":"{}"},
                {"type":"function_call_output","call_id":"toolu_1","output":"contents"}
            ],
            "tools":[{"type":"function","name":"read_file","description":"Read","parameters":{"type":"object"}}]
        });
        let result = messages_request(&body).unwrap();
        assert_eq!(result["messages"][1]["content"][0]["type"], "tool_use");
        assert_eq!(result["messages"][2]["content"][0]["tool_use_id"], "toolu_1");
        assert_eq!(result["tools"][0]["input_schema"]["type"], "object");

        let mut state = Accumulator::default();
        for event in [
            r#"{"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":15,"cache_read_input_tokens":2}}}"#,
            r#"{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"read_file","input":{}}}"#,
            r#"{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"a.kt\"}"}}"#,
            r#"{"type":"content_block_stop","index":0}"#,
            r#"{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":8}}"#,
        ] {
            state.push_messages(event).unwrap();
        }
        let output = state.finish().unwrap();
        assert!(matches!(&output[0], ResponseEvent::OutputItemDone(ResponseItem::FunctionCall { call_id, .. }) if call_id == "toolu_1"));
        assert!(matches!(&output[1], ResponseEvent::Completed { token_usage: Some(usage), .. } if usage.input_tokens == 17 && usage.output_tokens == 8));
    }

    #[test]
    fn accumulates_fragmented_function_arguments_and_usage() {
        let mut state = Accumulator::default();
        state.push(r#"{"id":"turn","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"read_file","arguments":"{\"path\":"}}]}}]}"#).unwrap();
        state.push(r#"{"id":"turn","choices":[{"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"a.kt\"}"}}]}}]}"#).unwrap();
        state.push(r#"{"id":"turn","choices":[],"usage":{"prompt_tokens":100,"completion_tokens":12,"total_tokens":112}}"#).unwrap();
        let result = state.finish().unwrap();
        assert!(matches!(&result[0], ResponseEvent::OutputItemDone(ResponseItem::FunctionCall { call_id, arguments, .. })
            if call_id == "call_1" && arguments == r#"{"path":"a.kt"}"#));
        assert!(matches!(&result[1], ResponseEvent::Completed { token_usage: Some(usage), .. } if usage.input_tokens == 100));
    }
}
