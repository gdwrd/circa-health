package com.nsheremet.circa.ui

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** A local HTTP server for screen tests: [answer] gets the method and the path and gives the JSON body, or null for a 500. Each request has its own thread, so that an answer may wait. */
internal class TinyServer(@Volatile var answer: (method: String, path: String) -> String? = { _, _ -> null }) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        client.use {
                            val input = it.getInputStream().bufferedReader()
                            val line = input.readLine() ?: return@use
                            val length = generateSequence { input.readLine() }.takeWhile { h -> h.isNotEmpty() }.toList()
                                .firstOrNull { h -> h.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                            repeat(length) { input.read() }
                            val (method, path) = line.split(' ')
                            val body = answer(method, path)
                            val bytes = body.orEmpty().toByteArray()
                            it.getOutputStream().write("HTTP/1.1 ${if (body == null) "500 Error" else "200 OK"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes)
                        }
                    }
                }
            }
        }
    }

    fun close() = socket.close()
}
