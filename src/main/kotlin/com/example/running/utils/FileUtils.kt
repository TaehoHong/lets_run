package com.example.running.utils

import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Paths


fun readResourceAsString(resourcePath: String): String {
    if (resourcePath.startsWith("file:")) return Files.readString(Paths.get(URI.create(resourcePath)))
    val inputStream: InputStream? = Thread.currentThread().contextClassLoader.getResourceAsStream(resourcePath)
    requireNotNull(inputStream) { "Resource not found: $resourcePath" }
    return inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}