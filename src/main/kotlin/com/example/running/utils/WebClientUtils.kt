package com.example.running.utils

import org.springframework.util.MultiValueMap
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient

object WebClientUtils {
    fun postForm(url: String, form: MultiValueMap<String, String>): String? =
        WebClient.create()
            .post()
            .uri(url)
            .body(BodyInserters.fromFormData(form))
            .retrieve()
            .bodyToMono(String::class.java)
            .block()
}
