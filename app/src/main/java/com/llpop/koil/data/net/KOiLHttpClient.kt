package com.llpop.koil.data.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * 全 App 唯一的 Ktor client 构造入口。
 *
 * 收这一层的理由：原先四个网络模块（定位 / 汇率 / 油价 / WebDAV）各写一遍
 * `HttpClient { install(HttpTimeout) … }`，超时还分四档（8s / 15s / 8s / 15s）。重复本身不算错，
 * 错在改超时策略要改四处，漏一处就成了「看起来统一、实际不统一」。收敛后超时只从 [create]
 * 的入参进来，口径仍按业务分档，写法只有一处。
 *
 * 别和「整轮预算」混为一谈：client 的 `HttpTimeout` 是单次请求的天花板；油价网络里的 CDN 4s、
 * 发改委分页 6s、汇率后台刷新 8s 是外层 `withTimeoutOrNull` 的整轮预算，不属于 client 配置，
 * 也不经过这个工厂。
 *
 * 不做成「全 App 共用一个 client」：那要把各模块超时改成请求级 `timeout { }`，四个构造签名与
 * 九处单测注入点都得跟着改，而本 App 并发只有「油价 / 汇率 / 同步 / 定位各一路」，命中不了
 * 连接复用——风险大过收益，故只统一写法、不合并实例。
 *
 * engine 参数仅用于单测注入 `MockEngine`；生产不传，走 Ktor 默认引擎。各模块保留这个可空参数，
 * 是因为测试要拿真实 client 行为而不是手工构造假响应。
 */
object KOiLHttpClient {

    /**
     * 构造一个带统一超时的 client。
     *
     * @param timeoutMs 请求 / 连接 / 套接字三个超时都用这一个值——四个模块原本就是三档取同一数，
     *   拆开只会让人以为它们分别可调。
     * @param engine 仅单测注入，生产不传。
     * @param json 需要 `ContentNegotiation` 的模块传它；传 null 则只装超时，响应体由调用方自己解。
     */
    fun create(
        timeoutMs: Long,
        engine: HttpClientEngine? = null,
        json: Json? = null,
    ): HttpClient {
        val config: HttpClientConfig<*>.() -> Unit = {
            install(HttpTimeout) {
                requestTimeoutMillis = timeoutMs
                connectTimeoutMillis = timeoutMs
                socketTimeoutMillis = timeoutMs
            }
            if (json != null) {
                install(ContentNegotiation) { json(json) }
            }
        }
        return if (engine == null) HttpClient(config) else HttpClient(engine, config)
    }
}
