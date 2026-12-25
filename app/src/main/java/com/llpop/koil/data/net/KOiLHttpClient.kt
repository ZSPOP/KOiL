package com.llpop.koil.data.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * The single Ktor client construction entry point for the whole app.
 *
 * Why this layer: the four network modules (location / FX / oil price / WebDAV) each used to write
 * `HttpClient { install(HttpTimeout) … }` with four different timeout tiers (8s / 15s / 8s / 15s). Duplication alone is not a fault;
 * the fault is that changing the timeout policy meant changing four places, and missing one produced "looks unified, actually not". After consolidation the timeout comes only from [create]'s
 * argument, the tiers still follow each business, and there is only one place to write it.
 *
 * Do not confuse this with the "whole-round budget": the client's `HttpTimeout` is one request's ceiling; the oil-price network's 4s CDN, the
 * 6s NDRC pagination and the 8s background FX refresh are the outer `withTimeoutOrNull` whole-round budgets, not client configuration and
 * they do not go through this factory.
 *
 * It is deliberately not "one client shared by the whole app": that would turn each module's timeout into a per-request `timeout { }`, and all four constructor signatures plus
 * nine unit-test injection points would have to change, while this app's concurrency is only "one each for oil price / FX / sync / location", so connection
 * reuse is never hit — risk outweighs benefit, hence a unified style without merged instances.
 *
 * The engine parameter exists only for unit tests to inject `MockEngine`; production passes nothing and uses Ktor's default engine. Each module keeps this nullable parameter
 * because the tests need real client behaviour rather than hand-built fake responses.
 */
object KOiLHttpClient {

    /**
     * Builds a client with a unified timeout.
     *
     * @param timeoutMs used for the request / connect / socket timeouts alike — the four modules always took the same number across their three tiers,
     *   and splitting them would only suggest they are separately tunable.
     * @param engine unit-test injection only; production passes nothing.
     * @param json passed by modules that need `ContentNegotiation`; null installs the timeout only and the caller decodes the body itself.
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
