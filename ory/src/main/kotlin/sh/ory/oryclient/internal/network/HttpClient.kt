package sh.ory.oryclient.internal.network

/** The transport seam. Repositories depend on this, never on OkHttp directly. */
internal interface HttpClient {
    suspend fun <R> send(request: FrontendRequest<R>): HttpResponse<R>
}
