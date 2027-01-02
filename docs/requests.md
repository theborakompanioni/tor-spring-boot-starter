# Requests Through Tor

- [`TorHttpClient`](#torhttpclient)
- [Separate identities](#separate-identities)
- [Other clients](#other-clients)
- [Ordinary `RestClient`s use HttpClient 5](#ordinary-restclients-use-httpclient-5)

## `TorHttpClient`

Provides an Apache HttpClient 5 that sends all requests through Tor, see the [example](../readme.md#send-requests-through-tor).

- It never bypasses Tor: while Tor is not available, requests fail with a `ConnectException`.
- To inject the client itself, use `@Qualifier("torHttpClient") CloseableHttpClient`. To replace it, define a bean with this name.
- With `org.tbk.tor.enabled: false`, there is none: inject an `ObjectProvider<TorHttpClient>` if your application must cope with
  that.
- An external SOCKS proxy must support username and password. Tor does, `ssh -D` does not.
- Tor is slow at times. Prefer long timeouts to retries:

```java
@Bean
TorHttpClientBuilderCustomizer torTimeouts() {
    return builder -> builder.setDefaultRequestConfig(RequestConfig.custom()
            .setResponseTimeout(Timeout.ofMinutes(2))
            .build());
}
```

The client opens up to 20 connections per host and 100 altogether. To change that, or e.g. the connect timeout or TLS:

```java
@Bean
TorConnectionManagerCustomizer torConnections() {
    return connections -> connections.setMaxConnPerRoute(50).setMaxConnTotal(200);
}
```

Do not replace the connection manager of the client: it is what routes the requests through Tor.

## Separate Identities

By default, requests can share a Tor circuit: servers see the same address, and can link the requests. To avoid this, create
a client per identity, e.g. per user or job, each with its own key. `torClient` is the bean of type `TorClient`:

```java
CloseableHttpClient alice = SimpleTorHttpClient5Builder.tor(torClient, "alice").build();
CloseableHttpClient bob = SimpleTorHttpClient5Builder.tor(torClient, "bob").build();
```

`EmbeddedTorClient.newIdentity()` is different: it switches all new connections of the application to new circuits, at most every
10 seconds. Use it for a fresh start, or if an onion service seems unreachable.

- Open connections keep their circuit. Close the client to get rid of them.
- A new circuit can have the same address as before, and the address of a key changes after a while.
- Cookies and logins link requests regardless of the circuit.

These clients repeat requests that are answered with 429 or 503, unlike `TorHttpClient`. Call `disableAutomaticRetries()` on the
builder to avoid this.

## Other Clients

Clients that support SOCKS proxies can use Tor, too, e.g. OkHttp:

```java
Proxy tor = new Proxy(Proxy.Type.SOCKS, torClient.getSocksAddress());
OkHttpClient client = new OkHttpClient.Builder().proxy(tor).build();
```

- **Do not use the `HttpClient` of the JDK** (`java.net.http`): it ignores SOCKS proxies without an error and connects directly.
- The client must leave host names to the proxy. OkHttp does.
- The address can change if the embedded Tor is restarted. To be safe, ask for it for each connection, e.g. in a `ProxySelector`.

To check a client, request https://check.torproject.org/api/ip.

## Ordinary `RestClient`s Use HttpClient 5

The starter adds Apache HttpClient 5 to the classpath, so Spring also uses it for your ordinary `RestClient`s, instead of the
client of the JDK. They still do **not** use Tor, but other defaults apply, e.g. fewer parallel connections per host. To switch
back:

```yaml
spring.http.clients.imperative.factory: jdk
```

This does not apply to `RestClient.create()` and `RestClient.builder()`: set a `JdkClientHttpRequestFactory` there. If you only
publish your application, you can also exclude the module `spring-tor-http-client`, which brings in HttpClient 5.
