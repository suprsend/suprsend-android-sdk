package app.suprsend.testing

import app.suprsend.base.NetworkClient
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseStatus
import java.util.concurrent.CopyOnWriteArrayList

/** Records every request and answers through [handler]. Replaces HTTP in unit tests. */
internal class FakeNetworkClient : NetworkClient() {

    class Request(val method: String, val url: String, val body: String?, val headers: Map<String, String> = emptyMap()) {
        /** Path after `/preference`, without the query: "/", "/category/marketing/", … */
        val endpoint: String get() = url.substringAfter("/preference").substringBefore("?")
        val query: String get() = url.substringAfter("?", "")
        val isFetch: Boolean get() = method == "GET" && endpoint == "/"
    }

    val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    var handler: (Request) -> ApiResponse = { ok("{}") }

    override fun httpCall(
        url: String,
        authorization: String,
        date: String,
        requestJson: String?,
        requestMethod: String,
        headers: Map<String, String>?
    ): ApiResponse {
        val request = Request(requestMethod, url, requestJson, headers.orEmpty())
        requests.add(request)
        return handler(request)
    }

    fun patches() = requests.filter { it.method == "PATCH" }

    fun fetches() = requests.filter { it.isFetch }

    companion object {
        fun ok(body: String) = ApiResponse(ResponseStatus.SUCCESS, 200, body)

        fun status(code: Int, body: String) =
            ApiResponse(if (code >= 400) ResponseStatus.ERROR else ResponseStatus.SUCCESS, code, body)
    }
}
