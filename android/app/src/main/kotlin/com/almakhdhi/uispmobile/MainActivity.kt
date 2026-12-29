package com.almakhdhi.uispmobile

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class MainActivity : FlutterActivity() {
    private val channelName = "com.almakhdhi.uispmobile/recovery"
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName).setMethodCallHandler { call, result ->
            if (call.method == "tftpUpload") {
                val ip = call.argument<String>("ip") ?: ""
                val path = call.argument<String>("path") ?: ""
                val filename = call.argument<String>("filename") ?: "firmware.bin"
                Thread {
                    try {
                        val file = File(path)
                        if (!file.isFile || !file.canRead()) throw IllegalArgumentException("Firmware file cannot be read")
                        val message = TftpWriter.upload(ip, file, filename)
                        runOnUiThread { result.success(message) }
                    } catch (e: Exception) {
                        runOnUiThread { result.error("TFTP_UPLOAD_FAILED", e.message ?: e.javaClass.simpleName, null) }
                    }
                }.start()
            } else result.notImplemented()
        }
    }
}

private object TftpWriter {
    private const val PORT = 69
    private const val BLOCK_SIZE = 512
    private const val TIMEOUT_MS = 4000
    private const val RETRIES = 5

    fun upload(host: String, file: File, remoteName: String): String {
        val address = InetAddress.getByName(host)
        DatagramSocket().use { socket ->
            socket.soTimeout = TIMEOUT_MS
            val request = byteArrayOf(0, 2) + remoteName.toByteArray(Charsets.US_ASCII) + byteArrayOf(0) + "octet".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
            socket.send(DatagramPacket(request, request.size, address, PORT))
            val first = receiveWithRetry(socket, request, address, PORT)
            val firstData = first.data
            val firstLen = first.length
            if (firstLen >= 4 && firstData[0].toInt() == 0 && firstData[1].toInt() == 5) {
                val msg = String(firstData, 4, firstLen - 4, Charsets.UTF_8)
                throw IllegalStateException("TFTP server rejected request: $msg")
            }
            if (!isAck(firstData, firstLen, 0)) throw IllegalStateException("Unexpected TFTP response; expected ACK block 0")
            val serverAddress = first.address
            val serverPort = first.port
            var block = 1
            file.inputStream().buffered().use { input ->
                var finished = false
                while (!finished) {
                    val data = ByteArray(BLOCK_SIZE)
                    var actual = 0
                    while (actual < BLOCK_SIZE) {
                        val count = input.read(data, actual, BLOCK_SIZE - actual)
                        if (count < 0) break
                        if (count > 0) actual += count
                    }
                    val packet = ByteArray(4 + actual)
                    packet[0] = 0; packet[1] = 3
                    packet[2] = ((block shr 8) and 0xff).toByte(); packet[3] = (block and 0xff).toByte()
                    if (actual > 0) System.arraycopy(data, 0, packet, 4, actual)
                    var acked = false
                    var attempt = 0
                    while (!acked && attempt < RETRIES) {
                        socket.send(DatagramPacket(packet, packet.size, serverAddress, serverPort))
                        try {
                            val response = ByteArray(516)
                            val reply = DatagramPacket(response, response.size)
                            socket.receive(reply)
                            if (reply.address != serverAddress || reply.port != serverPort) continue
                            if (reply.length >= 4 && response[1].toInt() == 5) {
                                throw IllegalStateException("TFTP error: " + String(response, 4, reply.length - 4, Charsets.UTF_8))
                            }
                            if (isAck(response, reply.length, block)) acked = true
                        } catch (_: SocketTimeoutException) { attempt++ }
                    }
                    if (!acked) throw SocketTimeoutException("No ACK for TFTP block $block after $RETRIES attempts")
                    finished = actual < BLOCK_SIZE
                    block = (block + 1) and 0xffff
                    if (block == 0) block = 1
                }
            }
            return "TFTP transfer completed (${file.length()} bytes). Verify device reboot/status before disconnecting."
        }
    }

    private fun receiveWithRetry(socket: DatagramSocket, packet: ByteArray, address: InetAddress, port: Int): DatagramPacket {
        var attempt = 0
        while (attempt < RETRIES) {
            try {
                val data = ByteArray(516)
                val reply = DatagramPacket(data, data.size)
                socket.receive(reply)
                if (reply.address == address) return reply
            } catch (_: SocketTimeoutException) { attempt++ }
            if (attempt < RETRIES) socket.send(DatagramPacket(packet, packet.size, address, port))
        }
        throw SocketTimeoutException("No response from TFTP recovery service at $address:$port")
    }

    private fun isAck(data: ByteArray, length: Int, block: Int): Boolean =
        length >= 4 && data[0].toInt() == 0 && data[1].toInt() == 4 &&
            (data[2].toInt() and 0xff) == ((block shr 8) and 0xff) && (data[3].toInt() and 0xff) == (block and 0xff)
}
