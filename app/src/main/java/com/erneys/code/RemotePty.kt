package com.erneys.code

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayInputStream

/** Real remote SSH PTY. Password is ephemeral; no Vault, provider context, agent access or host-key bypass. */
internal class RemotePty {
    @Volatile private var closed = false
    @Volatile private var session: Session? = null
    @Volatile private var shell: ChannelShell? = null
    val transcript = MutableStateFlow("")
    val status = MutableStateFlow("disconnected")

    fun connect(host: String, port: Int, user: String, knownHost: String, password: ByteArray) {
        try {
            require(!closed && host.matches(Regex("[A-Za-z0-9.:-]{1,253}")) && port in 1..65535)
            require(user.isNotBlank() && user.length <= 128 && user.none(Char::isISOControl))
            val entry = knownHost.trim().split(Regex("\\s+"))
            val exactHost = if (port == 22) host else "[$host]:$port"
            require(entry.size >= 3 && entry[0] == exactHost && entry[1] in setOf("ssh-ed25519", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521", "ssh-rsa") &&
                knownHost.none { it == '\r' || it == '\n' }) { "Provide the exact trusted known_hosts entry" }
            status.value = "connecting"
            val jsch = JSch()
            jsch.setKnownHosts(ByteArrayInputStream((knownHost.trim() + "\n").toByteArray()))
            val connection = jsch.getSession(user, host, port)
            session = connection
            if (closed) return
            connection.setConfig("StrictHostKeyChecking", "yes")
            connection.setConfig("PreferredAuthentications", "password")
            connection.setPassword(password)
            connection.connect(15_000)
            if (closed) return
            val channel = connection.openChannel("shell") as ChannelShell
            shell = channel
            channel.setPty(true)
            channel.setPtyType("dumb", 80, 30, 0, 0)
            val reader = channel.inputStream.bufferedReader()
            channel.connect(10_000)
            if (closed) return
            status.value = "connected"
            val buffer = CharArray(2048)
            while (!closed) {
                val n = reader.read(buffer)
                if (n < 0) break
                val text = String(buffer, 0, n).filter { !it.isISOControl() || it == '\n' || it == '\r' || it == '\t' }
                transcript.update { (it + text.replace("\r\n", "\n")).takeLast(64_000) }
            }
        } catch (e: Exception) {
            if (!closed) status.value = "connection_failed"
        } finally {
            password.fill(0)
            disconnect()
        }
    }

    @Synchronized fun send(text: String) {
        val channel = shell ?: return
        if (!channel.isConnected || closed) return
        runCatching { channel.outputStream.write(text.toByteArray()); channel.outputStream.flush() }
    }
    fun disconnect() {
        closed = true
        runCatching { shell?.disconnect() }
        runCatching { session?.disconnect() }
        shell = null; session = null
        if (status.value != "connection_failed") status.value = "disconnected"
    }
}
