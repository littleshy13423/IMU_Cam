package com.example.imu_cam.rtk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.util.Base64

class NtripClient(
    private val host: String,
    private val port: Int,
    private val mountPoint: String,
    private val username: String = "",
    private val password: String = "",
    private val onRtcm: (ByteArray) -> Unit,
    private val ggaProvider: () -> String?,
) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        stop()
        job = scope.launch {
            while (isActive) {
                val connected = runCatching { connectOnce() }.isSuccess
                if (!connected) {
                    delay(RETRY_MS)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun connectOnce() = withContext(Dispatchers.IO) {
        Socket(host, port).use { socket ->
            val output = socket.getOutputStream()
            val input = socket.getInputStream()
            sendRequest(output)
            val reader = BufferedReader(InputStreamReader(input))
            val statusLine = reader.readLine() ?: error("NTRIP 无响应")
            if (!statusLine.contains("200")) {
                error("NTRIP 连接失败: $statusLine")
            }
            while (reader.ready() && reader.read() >= 0) {
                // 跳过 HTTP 响应头
            }
            val buffer = ByteArray(4096)
            while (true) {
                ggaProvider()?.let { gga ->
                    output.write("$gga\r\n".toByteArray())
                    output.flush()
                }
                val read = input.read(buffer)
                if (read <= 0) break
                onRtcm(buffer.copyOf(read))
            }
        }
    }

    private fun sendRequest(output: java.io.OutputStream) {
        val auth = if (username.isNotBlank()) {
            Base64.getEncoder().encodeToString("$username:$password".toByteArray())
        } else {
            ""
        }
        val request = buildString {
            append("GET /$mountPoint HTTP/1.0\r\n")
            append("User-Agent: IMU_Cam NTRIP Client\r\n")
            append("Accept: */*\r\n")
            append("Connection: close\r\n")
            if (auth.isNotEmpty()) {
                append("Authorization: Basic $auth\r\n")
            }
            append("\r\n")
        }
        output.write(request.toByteArray())
        output.flush()
    }

    companion object {
        private const val RETRY_MS = 5000L
    }
}
