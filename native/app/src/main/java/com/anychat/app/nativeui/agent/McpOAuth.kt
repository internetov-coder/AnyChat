package com.anychat.app.nativeui.agent

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class McpOAuthSession(
    val clientId: String,
    val clientSecret: String?,
    val tokenEndpoint: String,
    val accessToken: String,
    val refreshToken: String?,
    val expiresAt: Long?,
    val resource: String,
)

internal data class McpAuthServer(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String?,
    val scopes: List<String>,
    val resource: String,
)

internal data class McpOAuthClientInfo(val clientId: String, val clientSecret: String?)

internal data class PendingMcpSignIn(
    val serverId: String, val server: McpAuthServer, val client: McpOAuthClientInfo,
    val pkce: McpPkce, val state: String,
)

class McpOAuthException(message: String) : IOException(message)

internal data class McpPkce(val verifier: String, val challenge: String) {
    companion object {
        fun create(random: SecureRandom = SecureRandom()): McpPkce {
            val verifier = base64Url(ByteArray(48).also(random::nextBytes))
            val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            return McpPkce(verifier, challenge)
        }

        private fun base64Url(bytes: ByteArray): String =
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}

internal class McpOAuthStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mcp_oauth", Context.MODE_PRIVATE)
    private val vault = ProviderKeyVault()
    private val gson = Gson()

    fun load(serverId: String): McpOAuthSession? {
        val stored = prefs.getString(serverId, null) ?: return null
        return runCatching {
            val raw = vault.decrypt(stored)
            gson.fromJson(raw, McpOAuthSession::class.java)
        }.getOrNull()?.takeIf { it.accessToken.isNotBlank() }
    }

    fun save(serverId: String, session: McpOAuthSession) {
        val encrypted = runCatching { vault.encrypt(gson.toJson(session)) }.getOrNull()
        if (encrypted != null) prefs.edit().putString(serverId, encrypted).apply()
    }

    fun clear(serverId: String) {
        prefs.edit().remove(serverId).apply()
    }

    fun savePending(pending: PendingMcpSignIn) {
        val encrypted = runCatching { vault.encrypt(gson.toJson(pending)) }.getOrNull() ?: return
        prefs.edit().putString(PENDING_KEY, encrypted).apply()
    }

    fun loadPending(): PendingMcpSignIn? {
        val stored = prefs.getString(PENDING_KEY, null) ?: return null
        return runCatching {
            val raw = vault.decrypt(stored)
            gson.fromJson(raw, PendingMcpSignIn::class.java)
        }.getOrNull()?.takeIf { it.state.isNotBlank() && it.serverId.isNotBlank() }
    }

    fun clearPending() {
        prefs.edit().remove(PENDING_KEY).apply()
    }

    private companion object { const val PENDING_KEY = "__pending_sign_in__" }
}

internal class McpOAuth(private val clock: () -> Long = System::currentTimeMillis) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun discover(serverUrl: String, resourceMetadataUrl: String?): McpAuthServer {
        val server = serverUrl.trim().toHttpUrlOrNull() ?: throw McpOAuthException("The server address is not valid")
        val resourceMetadata = (listOfNotNull(resourceMetadataUrl) + wellKnown(server, "oauth-protected-resource"))
            .firstNotNullOfOrNull { fetchJson(it) }
        val issuer = resourceMetadata?.getAsJsonArray("authorization_servers")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
            ?.toHttpUrlOrNull() ?: server.newBuilder().encodedPath("/").build()
        val metadata = (wellKnown(issuer, "oauth-authorization-server") + wellKnown(issuer, "openid-configuration"))
            .firstNotNullOfOrNull { fetchJson(it) }
            ?: throw McpOAuthException("The server does not publish how to sign in")
        return McpAuthServer(
            authorizationEndpoint = metadata.str("authorization_endpoint") ?: throw McpOAuthException("No authorization endpoint"),
            tokenEndpoint = metadata.str("token_endpoint") ?: throw McpOAuthException("No token endpoint"),
            registrationEndpoint = metadata.str("registration_endpoint"),
            scopes = resourceMetadata?.getAsJsonArray("scopes_supported")?.mapNotNull { it.takeIf { item -> item.isJsonPrimitive }?.asString }.orEmpty(),
            resource = resourceMetadata?.str("resource") ?: serverUrl.trim(),
        )
    }

    suspend fun register(server: McpAuthServer, redirectUri: String, clientName: String): McpOAuthClientInfo {
        val endpoint = server.registrationEndpoint ?: throw McpOAuthException("The server does not support automatic app registration")
        val body = JsonObject().apply {
            addProperty("client_name", clientName)
            add("redirect_uris", JsonArray().apply { add(redirectUri) })
            add("grant_types", JsonArray().apply { add("authorization_code"); add("refresh_token") })
            add("response_types", JsonArray().apply { add("code") })
            addProperty("token_endpoint_auth_method", "none")
        }
        val reply = post(Request.Builder().url(endpoint).post(body.toString().toRequestBody(JSON)).build())
        return McpOAuthClientInfo(
            reply.str("client_id") ?: throw McpOAuthException("Registration returned no client id"),
            reply.str("client_secret"),
        )
    }

    fun authorizationUrl(server: McpAuthServer, client: McpOAuthClientInfo, redirectUri: String, pkce: McpPkce, state: String): String =
        server.authorizationEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", client.clientId)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("code_challenge", pkce.challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("resource", server.resource)
            .apply { if (server.scopes.isNotEmpty()) addQueryParameter("scope", server.scopes.joinToString(" ")) }
            .build().toString()

    suspend fun exchange(server: McpAuthServer, client: McpOAuthClientInfo, code: String, redirectUri: String, pkce: McpPkce): McpOAuthSession {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", client.clientId)
            .add("code_verifier", pkce.verifier)
            .add("resource", server.resource)
            .apply { client.clientSecret?.let { add("client_secret", it) } }
            .build()
        val reply = post(Request.Builder().url(server.tokenEndpoint).post(form).build())
        return session(reply, client, server.tokenEndpoint, server.resource, null)
    }

    suspend fun refresh(session: McpOAuthSession): McpOAuthSession {
        val refreshToken = session.refreshToken ?: throw McpOAuthException("Sign in again, there is no refresh token")
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", session.clientId)
            .add("resource", session.resource)
            .apply { session.clientSecret?.let { add("client_secret", it) } }
            .build()
        val reply = post(Request.Builder().url(session.tokenEndpoint).post(form).build())
        return session(reply, McpOAuthClientInfo(session.clientId, session.clientSecret), session.tokenEndpoint, session.resource, refreshToken)
    }

    private fun session(reply: JsonObject, client: McpOAuthClientInfo, tokenEndpoint: String, resource: String, previousRefresh: String?) =
        McpOAuthSession(
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            tokenEndpoint = tokenEndpoint,
            accessToken = reply.str("access_token") ?: throw McpOAuthException(reply.str("error_description") ?: "No access token in the reply"),
            refreshToken = reply.str("refresh_token") ?: previousRefresh,
            expiresAt = reply.get("expires_in")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong?.let { clock() + it * 1000L },
            resource = resource,
        )

    private fun wellKnown(base: HttpUrl, suffix: String): List<String> {
        val path = base.encodedPath.trimEnd('/')
        val withPath = base.newBuilder().encodedPath("/.well-known/$suffix$path").query(null).build()
        val atRoot = base.newBuilder().encodedPath("/.well-known/$suffix").query(null).build()
        return listOf(withPath, atRoot).map { it.toString() }.distinct()
    }

    private suspend fun fetchJson(url: String): JsonObject? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val text = response.body?.string().orEmpty()
                    JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject
                } else null
            }
        }.getOrNull()
    }

    private suspend fun post(request: Request): JsonObject = withContext(Dispatchers.IO) {
        http.newCall(request.newBuilder().header("Accept", "application/json").build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val parsed = runCatching { JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()
            if (!response.isSuccessful) {
                throw McpOAuthException(parsed?.str("error_description") ?: parsed?.str("error") ?: "HTTP ${response.code}")
            }
            parsed ?: throw McpOAuthException("The server answered with something that is not JSON")
        }
    }

    private fun JsonObject.str(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
