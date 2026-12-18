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

// The full policy-filtered registry stays in the native thread. Only the wire copy is changed.
// No user/system message, mutation result, Git receipt or stored rollout is modified.
pub(super) fn compact_request(body: &mut Value) {
    let budget = std::env::var("ERNEYS_CONTEXT_BUDGET").ok()
        .and_then(|s| s.parse::<usize>().ok()).unwrap_or(16000);
    compact_workspace_request(body, budget);
}

// Metrics describe the serialized wire body and time until stream headers, not pure network RTT.
#[cfg(target_os = "android")]
pub(super) fn record_network_metric(event: &str, bytes: usize, elapsed_ms: u128, ok: bool) {
    use std::io::Write;
    let Some(path) = std::env::var_os("ERNEYS_NETWORK_METRICS") else { return; };
    if std::fs::metadata(&path).is_ok_and(|m| m.len() > 4 * 1024 * 1024) { return; }
    let request = std::env::var_os("ERNEYS_REQUEST_COUNTER")
        .and_then(|p| std::fs::read_to_string(p).ok())
        .and_then(|s| s.trim().parse::<usize>().ok());
    let at = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64).unwrap_or(0);
    let line = json!({"event":event,"at":at,"request":request,"serialized_bytes":bytes,
        "elapsed_ms":elapsed_ms.min(u64::MAX as u128) as u64,"ok":ok});
    if let Ok(mut file) = std::fs::OpenOptions::new().create(true).append(true).open(path) {
        let _ = writeln!(file, "{}", line);
    }
}

fn compact_workspace_request(body: &mut Value, budget: usize) {
    let Some(tools) = body["tools"].as_array() else { return; };
    if !tools.iter().any(|tool| tool["name"] == "tool_catalog") { return; }
    let core = ["tool_catalog", "workspace_permissions", "list_files", "list_tree", "read_file",
        "read_file_cached", "read_files_batch", "read_lines", "read_lines_batch", "search_matches", "search_symbols", "source_outline", "inspect_source", "git_status",
        "git_branch", "github_branches", "github_branch_status", "github_commits", "github_read_file", "terminal", "create_file", "write_file", "replace_text", "apply_patch",
        "edit_files_batch", "delete_file", "delete_files_batch", "create_directory", "git_diff",
        "git_stage", "git_stage_all", "git_commit", "git_push", "git_deliver"];
    let mut selected: HashSet<String> = core.iter().map(|name| (*name).to_owned()).collect();
    if budget >= 24000 {
        selected.extend(["file_info", "git_diff", "git_log", "search_files", "github_workflow_runs",
            "github_workflow_jobs", "github_job_logs"].iter().map(|name| (*name).to_owned()));
    }
    let Some(items) = body["input"].as_array() else { return; };
    for item in items {
        if item["type"] == "function_call" && item["name"] == "tool_catalog" {
            if let Ok(args) = serde_json::from_str::<Value>(value_str(&item["arguments"])) {
                let names: Vec<&str> = if let Some(array) = args["names"].as_array() {
                    array.iter().filter_map(Value::as_str).collect()
                } else { value_str(&args["names"]).split(',').collect() };
                selected.extend(names.into_iter().map(str::trim).filter(|name| !name.is_empty()).take(128).map(str::to_owned));
            }
        }
    }
    // Preserve definitions for recently used tools. Catalog expansion is scoped to actual registered tools.
    for item in items.iter().rev().filter(|item| item["type"] == "function_call").take(6) {
        selected.insert(value_str(&item["name"]).to_owned());
    }
    // If the broker reports stagnation, foreground targeted reads, edit and validation tools.
    // All permitted tools remain available through the catalog; never force a mutation or stop a task.
    let calls: HashMap<&str, &str> = items.iter().filter(|i| i["type"] == "function_call")
        .map(|i| (value_str(&i["call_id"]), value_str(&i["name"]))).collect();
    let focus = items.iter().rev().filter(|i| i["type"] == "function_call_output")
        .find_map(|i| {
            let name = calls.get(value_str(&i["call_id"]))?;
            if !matches!(*name, "read_lines" | "read_lines_batch" | "read_files_batch" | "inspect_source" | "search_matches" | "search_symbols" | "source_outline" | "terminal" | "list_tree" | "list_files" | "git_status") { return None; }
            let payload = serde_json::from_str::<Value>(&text_parts(&i["output"]).ok()?).ok()?;
            let stage = payload["work_progress"]["stage"].as_str()?;
            Some(stage == "focus" && payload["work_progress"]["stagnant_reads"].as_u64().unwrap_or(0) >= 2)
        }).unwrap_or(false);
    if focus {
        // Retain precise reads and all edit/delivery tools. Broad discovery stays accessible by catalog.
        for name in ["list_files", "list_tree", "search_files", "search_code"] {
            selected.remove(name);
        }
    }
    let filtered: Vec<Value> = tools.iter().filter(|tool| tool["type"] != "function" ||
        selected.contains(value_str(&tool["name"]))).cloned().collect();
    body["tools"] = json!(filtered);
    if focus {
        let instructions = value_str(&body["instructions"]).to_owned();
        body["instructions"] = json!(format!("{instructions}\nHost progress check: consecutive reads reused already delivered evidence. Do not restart investigation. If the user asked for an implementation, apply the smallest justified exact edit now, or batch only genuinely missing ranges with read_lines_batch. If the request is analysis-only, report the findings. Preserve tests and permissions; use tool_catalog if a permitted additional tool is needed."));
    }

    let body_output_reserve = body["max_output_tokens"].as_u64().unwrap_or(0).min(budget as u64) as usize;
    let Some(items) = body["input"].as_array_mut() else { return; };
    let read_names = ["read_file", "read_file_range", "read_lines", "read_lines_batch", "list_files", "list_tree",
        "search_matches", "search_symbols", "source_outline", "inspect_source", "search_code", "search_files", "read_file_cached", "read_files_batch"];
    let mut reads: HashMap<String, (String, String)> = HashMap::new();
    let known_receipt_args: Vec<String> = items.iter().filter(|item| item["type"] == "function_call")
        .map(|item| value_str(&item["arguments"]))
        .filter(|args| args.contains("known_receipt")).map(str::to_owned).collect();
    for item in items.iter() {
        if item["type"] != "function_call" { continue; }
        let name = value_str(&item["name"]);
        let arguments = value_str(&item["arguments"]);
        // Terminal lines is a read_lines alias. Never classify other terminal commands as reads.
        let terminal_lines = name == "terminal" && serde_json::from_str::<Value>(arguments).ok()
            .is_some_and(|a| value_str(&a["command"]).trim_start().starts_with("lines "));
        if !read_names.contains(&name) && !terminal_lines { continue; }
        let lower = arguments.to_ascii_lowercase();
        // Keep project instructions and receipt-bearing reads intact.
        if lower.contains("agents.md") || lower.contains("readme") || lower.contains("instructions") ||
            lower.contains("known_receipt") { continue; }
        reads.insert(value_str(&item["call_id"]).to_owned(), (if terminal_lines { "read_lines".to_owned() } else { name.to_owned() }, arguments.to_owned()));
    }
    // Keep receipt-bearing batches intact. Index their actual pages (not requested byte limits):
    // a later or earlier plain read of the exact same path, offset and text is redundant.
    // Never treat different contents or incomplete ranges as equivalent.
    let mut batch_pages: HashSet<(String, u64, String)> = HashSet::new();
    let mut cached_pages: HashSet<(String, u64, String)> = HashSet::new();
    for item in items.iter() {
        if item["type"] != "function_call_output" { continue; }
        let Some((name, args)) = reads.get(value_str(&item["call_id"])) else { continue; };
        let Ok(content) = text_parts(&item["output"]) else { continue; };
        let Ok(payload) = serde_json::from_str::<Value>(&content) else { continue; };
        if name == "read_files_batch" {
            if let Some(files) = payload["files"].as_array() {
                for file in files {
                    if let (Some(path), Some(offset), Some(page), Some(_receipt)) =
                        (file["path"].as_str(), file["offset"].as_u64(), file["page"].as_str(), file["receipt"].as_str()) {
                        batch_pages.insert((path.to_owned(), offset, page.to_owned()));
                    }
                }
            }
        } else if name == "read_file_cached" {
            if let (Ok(args), Some(page), Some(_receipt)) =
                (serde_json::from_str::<Value>(args), payload["content"].as_str(), payload["receipt"].as_str()) {
                if let Some(path) = args["path"].as_str() {
                    let offset = args["offset"].as_u64().or_else(|| args["offset"].as_str().and_then(|s| s.parse().ok())).unwrap_or(0);
                    cached_pages.insert((path.to_owned(), offset, page.to_owned()));
                }
            }
        }
    }
    let mut retained = HashSet::new();
    let mut retained_lines: HashSet<(String, u64, u64, String)> = HashSet::new();
    let mut kept_bytes = 0usize;
    let mut kept_pages = 0usize;
    // The configured context is in tokens; this is only a conservative source-byte budget.
    // Reserve the declared output and a share for instructions/tool schemas.
    let output = body_output_reserve;
    let source_budget = budget.saturating_sub(output).saturating_mul(2).clamp(4096, 512000);
    // Work backwards: the latest exact source copy is always retained.
    for item in items.iter_mut().rev() {
        if item["type"] != "function_call_output" { continue; }
        let id = value_str(&item["call_id"]);
        let Some((name, args)) = reads.get(id) else { continue; };
        let Ok(content) = text_parts(&item["output"]) else { continue; };
        if content.len() < 48 || content.contains("Tool failed") ||
            content.contains("\"success\":false") { continue; }
        let key = (name.clone(), args.clone(), content.clone());
        // Deduplicate identical numbered rows across overlapping reads, including terminal aliases.
        // Only compare same path/generation/text, and only against rows actually retained on wire.
        let mut candidate_rows = Vec::new();
        let compacted = if matches!(name.as_str(), "read_lines" | "read_lines_batch" | "inspect_source") {
            serde_json::from_str::<Value>(&content).ok().and_then(|mut payload| {
                prune_numbered_pages(&mut payload, &retained_lines, &mut candidate_rows);
                serde_json::to_string(&payload).ok()
            }).unwrap_or_else(|| content.clone())
        } else { content.clone() };
        let cross_duplicate = if matches!(name.as_str(), "read_file" | "read_file_range") {
            serde_json::from_str::<Value>(args).ok().and_then(|args| {
                let path = args["path"].as_str()?.to_owned();
                let offset = if name == "read_file" { 0 } else { args["offset"].as_u64().or_else(|| args["offset"].as_str().and_then(|s| s.parse().ok()))? };
                let page = (path, offset, content.clone());
                Some(batch_pages.contains(&page) || cached_pages.contains(&page))
            }).unwrap_or(false)
        } else { false };
        let duplicate = retained.contains(&key) || cross_duplicate;
        // Preserve full pages actually referenced by a later conditional receipt. Older unreferenced
        // structured pages may be compacted; the immutable native history remains available.
        let receipt_page = name == "read_file_cached" || name == "read_files_batch" || content.contains("receipt");
        let pinned = if receipt_page {
            match serde_json::from_str::<Value>(&content) {
                Ok(payload) => {
                    let mut receipts: Vec<&str> = payload["receipt"].as_str().into_iter().collect();
                    if let Some(files) = payload["files"].as_array() {
                        receipts.extend(files.iter().filter_map(|file| file["receipt"].as_str()));
                    }
                    receipts.is_empty() || receipts.iter().any(|receipt| known_receipt_args.iter().any(|args| args.contains(*receipt)))
                },
                Err(_) => true
            }
        } else { false };
        // Pinned receipts must not be removed, even if byte-identical; a later conditional call may need them.
        let omit = !pinned && (duplicate || compacted.len() >= 256 && kept_pages >= 2 && kept_bytes.saturating_add(compacted.len()) > source_budget);
        if !omit {
            kept_bytes = kept_bytes.saturating_add(compacted.len());
            kept_pages += 1;
            retained.insert(key);
            retained_lines.extend(candidate_rows);
            if compacted != content {
                item["output"] = if item["output"].is_string() { json!(compacted) } else {
                    json!([{"type":"input_text","text":compacted}])
                };
            }
            continue;
        }
        let note = if cross_duplicate {
            "[Repeated read result: identical path, offset and content in a receipt-bearing read. Use the full copy if retained; otherwise request that exact page.]"
        } else if duplicate && content.len() < 96 {
            "[Repeated read result: use the later copy.]"
        } else if duplicate {
            "[Repeated read result: an identical full result occurs later in this request. Use that copy.]"
        } else {
            "[Older read result omitted from wire context. Re-read the original path/range only if needed; do not supply a known_receipt for a page no longer visible. This is not a mutation receipt.]"
        };
        item["output"] = if item["output"].is_string() { json!(note) } else {
            json!([{"type":"input_text","text":note}])
        };
    }
}

type NumberedLine = (String, u64, u64, String);

fn prune_numbered_pages(payload: &mut Value, retained: &HashSet<NumberedLine>, candidates: &mut Vec<NumberedLine>) {
    if let (Some(path), Some(generation)) = (payload["path"].as_str().map(str::to_owned), payload["source_generation"].as_u64()) {
        if let Some(rows) = payload["lines"].as_array_mut() {
            let before = rows.len();
            rows.retain(|row| {
                if row["truncated"] == true { return true; }
                let (Some(number), Some(text)) = (row["line"].as_u64(), row["text"].as_str()) else { return true; };
                let key = (path.clone(), generation, number, text.to_owned());
                if retained.contains(&key) { false } else { candidates.push(key); true }
            });
            let omitted = before - rows.len();
            if omitted > 0 {
                payload["wire_repeated_lines"] = json!(omitted);
                payload["wire_note"] = json!("Identical numbered lines are retained in later visible source pages of the same path and generation. Use those exact copies; next_line is the original page cursor.");
            }
        }
    }
    if let Some(ranges) = payload["ranges"].as_array_mut() {
        for page in ranges { prune_numbered_pages(page, retained, candidates); }
    }
    if let Some(declarations) = payload["declarations"].as_array_mut() {
        for entry in declarations {
            if let Some(page) = entry.get_mut("source") { prune_numbered_pages(page, retained, candidates); }
        }
    }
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
        if body["parallel_tool_calls"].as_bool() == Some(true) ||
            std::env::var_os("ERNEYS_PARALLEL_CAPABLE").is_some() {
            translated["parallel_tool_calls"] = json!(body["parallel_tool_calls"].as_bool().unwrap_or(false));
        }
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
    fn parallel_wire_flag_survives_chat_translation_and_short_duplicate_reads_are_pruned() {
        let source = "line of source ".repeat(10);
        let mut body = json!({"model":"fixture","max_output_tokens":1024,"parallel_tool_calls":true,
            "tools":[{"type":"function","name":"tool_catalog","description":"catalog","parameters":{"type":"object"}},
                {"type":"function","name":"read_file","description":"read","parameters":{"type":"object"}}],
            "input":[{"type":"message","role":"user","content":[{"text":"Inspect source"}]},
                {"type":"function_call","call_id":"a","name":"read_file","arguments":"{\"path\":\"a.kt\"}"},
                {"type":"function_call_output","call_id":"a","output":source},
                {"type":"function_call","call_id":"b","name":"read_file","arguments":"{\"path\":\"a.kt\"}"},
                {"type":"function_call_output","call_id":"b","output":source}]});
        let original = body.clone();
        compact_workspace_request(&mut body, 8000);
        assert_eq!(body["input"][0], original["input"][0]);
        assert_eq!(body["input"][4], original["input"][4]);
        assert!(value_str(&body["input"][2]["output"]).contains("Repeated read"));
        let chat = request(&body, "max_tokens", false).unwrap();
        assert_eq!(chat["parallel_tool_calls"], true);
    }

    #[test]
    fn short_identical_search_results_are_pruned_without_losing_latest() {
        let mut body = json!({"tools":[{"type":"function","name":"tool_catalog"}],"input":[
            {"type":"function_call","name":"search_matches","call_id":"a","arguments":"{}"},
            {"type":"function_call_output","call_id":"a","output":"no matches in requested project source directory or matching files"},
            {"type":"function_call","name":"search_matches","call_id":"b","arguments":"{}"},
            {"type":"function_call_output","call_id":"b","output":"no matches in requested project source directory or matching files"}
        ]});
        compact_workspace_request(&mut body, 8000);
        assert!(value_str(&body["input"][1]["output"]).contains("Repeated read result"));
        assert_eq!(body["input"][3]["output"], "no matches in requested project source directory or matching files");
    }

    #[test]
    fn overlapping_line_pages_keep_only_later_exact_copies() {
        let mut earlier = json!({"path":"a.kt","source_generation":0,"next_line":4,"lines":[
            {"line":1,"text":"one"},{"line":2,"text":"two"},{"line":3,"text":"old"}]});
        let mut later = json!({"path":"a.kt","source_generation":0,"lines":[
            {"line":2,"text":"two"},{"line":3,"text":"changed"}]});
        let mut candidates = Vec::new();
        prune_numbered_pages(&mut later, &HashSet::new(), &mut candidates);
        let retained: HashSet<NumberedLine> = candidates.into_iter().collect();
        prune_numbered_pages(&mut earlier, &retained, &mut Vec::new());
        assert_eq!(earlier["wire_repeated_lines"], 1);
        assert_eq!(earlier["lines"].as_array().unwrap().len(), 2);
        assert_eq!(earlier["next_line"], 4);
        assert_eq!(earlier["lines"][1]["text"], "old");
        let mut new_generation = json!({"path":"a.kt","source_generation":1,"lines":[{"line":2,"text":"two"}]});
        prune_numbered_pages(&mut new_generation, &retained, &mut Vec::new());
        assert_eq!(new_generation["lines"].as_array().unwrap().len(), 1);
    }

    #[test]
    fn cross_tool_repeats_keep_receipt_and_different_versions() {
        let source = "current source line ".repeat(20);
        let old = "different source line ".repeat(20);
        let call = |id: &str, name: &str, args: &str| json!({"type":"function_call","call_id":id,"name":name,"arguments":args});
        let result = |id: &str, output: String| json!({"type":"function_call_output","call_id":id,"output":output});
        let batch = json!({"files":[{"path":"a.js","offset":0,"receipt":"r1","complete":true,"page":source}]}).to_string();
        let args = r#"{"path":"a.js"}"#;
        let mut body = json!({"tools":[{"type":"function","name":"tool_catalog"}],"input":[
            call("a","read_files_batch","{}"),result("a",batch.clone()),
            call("b","read_file",args),result("b",source.clone()),
            call("c","read_file",args),result("c",old.clone()),
            call("d","read_file",r#"{"path":"other.js"}"#),result("d",source.clone())
        ]});
        compact_workspace_request(&mut body, 32000);
        assert_eq!(body["input"][1]["output"], batch);
        assert!(value_str(&body["input"][3]["output"]).contains("receipt-bearing"));
        assert_eq!(body["input"][5]["output"], old);
        assert_eq!(body["input"][7]["output"], source);
    }

    #[test]
    fn catalog_exposes_more_than_eight_registered_names() {
        let names: Vec<String> = (0..12).map(|i| format!("extra_{i}")).collect();
        let mut tools: Vec<Value> = names.iter().map(|name| json!({"type":"function","name":name})).collect();
        tools.push(json!({"type":"function","name":"tool_catalog"}));
        let arguments = json!({"names":names.join(",") + ",not_registered"}).to_string();
        let mut body = json!({"tools":tools,"input":[{"type":"function_call","name":"tool_catalog","call_id":"c","arguments":arguments}]});
        compact_workspace_request(&mut body, 8000);
        assert_eq!(body["tools"].as_array().unwrap().len(), 13);
    }

    #[test]
    fn adaptive_registry_keeps_essential_authorized_mutations_and_diff() {
        let names = ["tool_catalog", "list_files", "delete_file", "git_diff", "git_stage", "git_stage_all", "git_commit", "git_push", "web_open"];
        let tools: Vec<Value> = names.iter().map(|name| json!({"type":"function","name":name})).collect();
        for budget in [8000, 16000, 32000] {
            let mut body = json!({"tools":tools,"input":[]});
            compact_workspace_request(&mut body, budget);
            let visible = body["tools"].as_array().unwrap();
            for name in &names[..8] {
                assert!(visible.iter().any(|tool| tool["name"].as_str() == Some(*name)), "missing {name}");
            }
            assert!(!visible.iter().any(|tool| tool["name"] == "web_open"));
        }
    }

    #[test]
    fn adaptive_context_keeps_unique_receipts_and_does_not_touch_other_requests() {
        let call = |id: &str, name: &str| json!({"type":"function_call","call_id":id,"name":name,"arguments":"{}"});
        let result = |id: &str, text: &str| json!({"type":"function_call_output","call_id":id,"output":text});
        let source = "source ".repeat(3000);
        let receipt = format!("receipt: unique page {}", "source ".repeat(3000));
        let mut body = json!({"tools":[{"type":"function","name":"tool_catalog"},{"type":"function","name":"git_log"}],
            "input":[call("r","read_file_cached"),result("r",&receipt),call("a","read_file"),result("a",&source),
                call("b","read_lines"),result("b",&source),call("c","list_tree"),result("c",&source)]});
        let original = body.clone();
        compact_workspace_request(&mut body, 8000);
        assert_eq!(body["input"][1], original["input"][1]);
        assert!(value_str(&body["input"][3]["output"]).contains("Older read result"));
        let mut wide = original.clone();
        compact_workspace_request(&mut wide, 32000);
        assert!(wide["tools"].as_array().unwrap().iter().any(|t| t["name"] == "git_log"));
        let mut no_catalog = original;
        no_catalog["tools"] = json!([{"type":"function","name":"git_log"}]);
        let before = no_catalog.clone();
        compact_workspace_request(&mut no_catalog, 8000);
        assert_eq!(no_catalog, before);
    }

    #[test]
    fn adaptive_wire_context_preserves_user_and_mutation_receipts() {
        let tool = |name: &str| json!({"type":"function","name":name,"parameters":{"type":"object"}});
        let call = |id: &str, name: &str, args: &str| json!({"type":"function_call","call_id":id,"name":name,"arguments":args});
        let result = |id: &str, text: &str| json!({"type":"function_call_output","call_id":id,"output":text});
        let source = "source line ".repeat(500);
        let mut body = json!({"tools":[tool("tool_catalog"),tool("read_file"),tool("git_commit"),tool("github_job_logs"),tool("web_open")],
            "input":[{"type":"message","role":"user","content":[{"text":"Keep every requirement"}]},
                call("a","read_file","{\"path\":\"a.kt\"}"),result("a",&source),
                call("b","read_file","{\"path\":\"a.kt\"}"),result("b",&source),
                call("c","git_commit","{}"),result("c","verified commit SHA"),
                call("d","tool_catalog","{\"names\":\"github_job_logs,not_registered\"}"),result("d","catalog")]});
        let before = body.clone();
        compact_workspace_request(&mut body, 8000);
        assert_eq!(body["input"][0], before["input"][0]);
        assert_eq!(body["input"][4], before["input"][4]);
        assert_eq!(body["input"][6], before["input"][6]);
        assert!(value_str(&body["input"][2]["output"]).contains("Repeated read"));
        assert!(body["tools"].as_array().unwrap().iter().any(|t| t["name"] == "github_job_logs"));
        assert!(!body["tools"].as_array().unwrap().iter().any(|t| t["name"] == "web_open" || t["name"] == "not_registered"));
        let chat = request(&body, "max_tokens", false).unwrap();
        assert!(chat["messages"].as_array().unwrap().iter().any(|m| m["content"] == "verified commit SHA"));
        assert!(messages_request(&body).is_ok());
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
