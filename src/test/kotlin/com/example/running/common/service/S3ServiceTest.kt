package com.example.running.common.service

import com.example.running.config.properties.S3Properties
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.http.*
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import kotlin.test.assertEquals

class S3ServiceTest {
    @Test
    fun `both stored paths and legacy URLs delete the uploaded object`() {
        val paths = mutableListOf<Pair<SdkHttpMethod, String>>()
        val transport = object : SdkHttpClient {
            override fun close() = Unit
            override fun prepareRequest(request: HttpExecuteRequest) = object : ExecutableHttpRequest {
                override fun abort() = Unit
                override fun call(): HttpExecuteResponse {
                    paths.add(request.httpRequest().method() to request.httpRequest().uri.rawPath)
                    return HttpExecuteResponse.builder()
                        .response(SdkHttpResponse.builder().statusCode(200).build()).build()
                }
            }
        }
        S3Client.builder().httpClient(transport).region(Region.AP_NORTHEAST_2)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
            .build().use { client ->
                val storage = S3Service(client, S3Properties(bucket = "test-bucket"))
                val path = storage.uploadProfileImage(7, MockMultipartFile("image", "photo.jpg", "image/jpeg", byteArrayOf(1)))
                storage.deleteProfileImage(path)
                storage.deleteProfileImage("https://test-bucket.s3.amazonaws.com$path")
                assertEquals(listOf(SdkHttpMethod.PUT to path, SdkHttpMethod.DELETE to path, SdkHttpMethod.DELETE to path), paths)
            }
    }
}
