// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.common.cache.CacheBuilder;
import com.google.common.net.InetAddresses;
import com.google.common.net.InternetDomainName;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.ssl.SslHandler;
import net.minecraft.server.network.EventLoopGroupHolder;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Downloads public textures from the selected game server's profile, without forwarding credentials. */
final class CollectedSkinDownload {
    private static final int TIMEOUT_MS = 5_000;
    private static final com.google.common.cache.Cache<String, InetAddress> PUBLIC_DNS = CacheBuilder.newBuilder()
            .maximumSize(32).expireAfterWrite(Duration.ofMinutes(1)).build();
    private static final java.util.Map<URI, SharedDownload> PENDING = new java.util.HashMap<>();
    private static final java.util.concurrent.ThreadPoolExecutor DOWNLOADS = new java.util.concurrent.ThreadPoolExecutor(
            2, 2, 30, TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16),
            Thread.ofPlatform().daemon().name("spark-fix-skin-download-", 1).factory());
    static { DOWNLOADS.allowCoreThreadTimeOut(true); }

    private CollectedSkinDownload() { }

    static byte[] fetch(URI uri) throws IOException {
        try (var request = new SkinRequest(30)) { return fetch(uri, request); }
    }

    static byte[] fetch(URI uri, SkinRequest request) throws IOException {
        request.check();
        if (!supported(uri)) return null;
        SharedDownload shared;
        boolean created;
        synchronized (PENDING) {
            shared = PENDING.get(uri);
            created = shared == null;
            if (created) { shared = new SharedDownload(uri); PENDING.put(uri, shared); }
            shared.users++;
        }
        SharedDownload subscribed = shared;
        var released = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable release = () -> { if (released.compareAndSet(false, true)) subscribed.release(); };
        long started = System.nanoTime();
        boolean failed = false;
        try (var registration = request.onCancel(release)) {
            if (created) shared.start();
            byte[] bytes = request.await(shared.result);
            return bytes == null ? null : bytes.clone();
        } catch (IOException | RuntimeException failure) { failed = true; throw failure; }
        finally {
            release.run();
            RuntimeMetrics.record(created ? "collection.skin_download" : "collection.skin_download_wait", started, failed);
            synchronized (PENDING) { RuntimeMetrics.gauge("collection.skin_requests", PENDING.size()); }
        }
    }

    private static final class SharedDownload {
        final URI uri;
        final SkinRequest request = new SkinRequest(30);
        final CompletableFuture<byte[]> result = new CompletableFuture<>();
        volatile java.util.concurrent.Future<?> task;
        int users; // Protected by PENDING.
        SharedDownload(URI uri) { this.uri = uri; }
        void start() {
            try {
                task = DOWNLOADS.submit(() -> {
                    try { request.check(); result.complete(fetchDirect(uri, request)); }
                    catch (Exception failure) { result.completeExceptionally(failure); }
                    finally { request.close(); synchronized (PENDING) { PENDING.remove(uri, this); } }
                });
                if (result.isCancelled()) { task.cancel(true); DOWNLOADS.remove((Runnable) task); }
            } catch (java.util.concurrent.RejectedExecutionException full) {
                result.completeExceptionally(new IOException("Skin download queue is full", full));
                request.close();
                synchronized (PENDING) { PENDING.remove(uri, this); }
            }
        }
        void release() {
            synchronized (PENDING) {
                if (--users != 0 || result.isDone()) return;
                PENDING.remove(uri, this);
            }
            // One subscriber leaving must not stop a download another subscriber still needs.
            request.cancel(); result.cancel(false);
            var running = task;
            if (running != null) { running.cancel(true); DOWNLOADS.remove((Runnable) running); }
        }
    }

    private static byte[] fetchDirect(URI uri, SkinRequest request) throws IOException {
        for (int redirects = 0; redirects <= 2; redirects++) {
            request.check();
            if (!supported(uri)) return null;
            InetAddress address = resolvePublic(uri.getHost(), request);
            if (address == null) return null;
            Reply reply = request(uri, address, request, CollectedPlayerImages.MAX_SKIN_PNG_BYTES, "image/png");
            if (reply.status == 200) return reply.bytes;
            if (reply.status == 301 || reply.status == 302 || reply.status == 303 || reply.status == 307 || reply.status == 308) {
                URI redirect = reply.location == null ? null : CollectedPlayerSkin.resolve(uri, reply.location);
                if (redirect == null || (tls(uri) && !tls(redirect))) return null;
                uri = redirect;
            } else {
                throw SkinFetchException.http(reply.status, reply.retryAfter);
            }
        }
        return null;
    }

    static boolean supported(URI uri) {
        return uri != null && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && (tls(uri) || "http".equalsIgnoreCase(uri.getScheme()))
                && (uri.getPort() == -1 || uri.getPort() == (tls(uri) ? 443 : 80));
    }

    private static boolean tls(URI uri) { return "https".equalsIgnoreCase(uri.getScheme()); }

    private static InetAddress resolvePublic(String host, SkinRequest request) throws IOException {
        boolean synthetic = false;
        for (InetAddress resolved : request.blocking(() -> InetAddress.getAllByName(host))) {
            if (publicAddress(resolved)) return resolved;
            byte[] ip = resolved.getAddress();
            // Some local DNS proxies use the benchmarking ranges as placeholders.
            synthetic |= ip.length == 4 ? (ip[0] & 255) == 198 && (ip[1] == 18 || ip[1] == 19)
                    : ip[0] == 0x20 && ip[1] == 1 && ip[2] == 0 && ip[3] == 2 && ip[4] == 0 && ip[5] == 0;
        }
        if (!synthetic || !InternetDomainName.isValid(host) || !InternetDomainName.from(host).isUnderPublicSuffix()) return null;
        InetAddress cached = PUBLIC_DNS.getIfPresent(host);
        if (cached != null) return cached;
        // Query only a public hostname, never the texture path. Do not dial the placeholder.
        for (String type : new String[]{"A", "AAAA"}) {
            request.check();
            InetAddress address = publicDns(host, type, request);
            if (address != null) { PUBLIC_DNS.put(host, address); return address; }
        }
        return null;
    }

    private static InetAddress publicDns(String host, String type, SkinRequest request) throws IOException {
        var uri = URI.create("https://cloudflare-dns.com/dns-query?type=" + type + "&name=" + host);
        // Preserve the existing trusted DoH route: a local DNS proxy may also
        // synthesize this fixed resolver's address. Texture URLs still dial only
        // checked public addresses. Isolate the blocking resolver transport so
        // cancellation releases skin workers even while a native call unwinds.
        byte[] bytes = request.blocking(() -> {
            var connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3_000);
            connection.setReadTimeout(3_000);
            connection.setRequestProperty("Accept", "application/dns-json");
            try {
                request.check();
                if (connection.getResponseCode() != 200) return null;
                try (var input = connection.getInputStream(); var output = new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[2048];
                    while (true) {
                        request.check();
                        int count = input.read(buffer, 0, Math.min(buffer.length, 16_385 - output.size()));
                        if (count < 0) return output.toByteArray();
                        output.write(buffer, 0, count);
                        if (output.size() > 16_384) return null;
                    }
                }
            } finally { connection.disconnect(); }
        });
        if (bytes == null) return null;
        try {
            var root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return null;
            var answers = root.getAsJsonObject().get("Answer");
            if (answers == null || !answers.isJsonArray()) return null;
            for (var element : answers.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                var data = element.getAsJsonObject().get("data");
                if (data == null || !data.isJsonPrimitive() || !data.getAsJsonPrimitive().isString()) continue;
                String value = data.getAsString();
                if (!InetAddresses.isInetAddress(value)) continue;
                var address = InetAddresses.forString(value);
                if (publicAddress(address)) return address;
            }
        } catch (JsonParseException malformed) { return null; }
        return null;
    }

    static boolean publicAddress(InetAddress address) {
        byte[] ip = address.getAddress();
        int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
        if (ip.length == 4) {
            return a != 0 && a != 10 && a != 127 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 169 && b == 254) && !(a == 172 && b >= 16 && b <= 31)
                    && !(a == 192 && (b == 168 || (b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
                    && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                    && !(a == 203 && b == 0 && c == 113);
        }
        return (a & 0xE0) == 0x20 && !(a == 0x20 && b == 2)
                && !(a == 0x20 && b == 1 && (c < 2 || (c == 0x0D && (ip[3] & 255) == 0xB8)))
                && !(a == 0x3F && b == 0xFF);
    }

    private record Reply(int status, String location, String retryAfter, byte[] bytes) { }

    private static Reply request(URI uri, InetAddress address, SkinRequest scope, int maxBytes, String accept) throws IOException {
        scope.check();
        boolean tls = tls(uri);
        int port = uri.getPort() != -1 ? uri.getPort() : tls ? 443 : 80;
        String host = uri.getHost();
        var worker = EventLoopGroupHolder.remote(false);
        var response = new CompletableFuture<Reply>();
        var connection = new Bootstrap().group(worker.eventLoopGroup()).channel(worker.channelCls())
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, TIMEOUT_MS)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) throws Exception {
                        if (tls) {
                            var engine = SSLContext.getDefault().createSSLEngine(host, port);
                            engine.setUseClientMode(true);
                            var parameters = engine.getSSLParameters();
                            parameters.setEndpointIdentificationAlgorithm("HTTPS");
                            engine.setSSLParameters(parameters);
                            channel.pipeline().addLast(new SslHandler(engine));
                        }
                        channel.pipeline().addLast(new HttpClientCodec(),
                                new HttpObjectAggregator(maxBytes),
                                new SimpleChannelInboundHandler<FullHttpResponse>() {
                                    @Override protected void channelRead0(ChannelHandlerContext ctx, FullHttpResponse message) {
                                        if (!message.decoderResult().isSuccess()) {
                                            response.completeExceptionally(message.decoderResult().cause());
                                            return;
                                        }
                                        int status = message.status().code();
                                        response.complete(new Reply(status, message.headers().get(HttpHeaderNames.LOCATION),
                                                message.headers().get(HttpHeaderNames.RETRY_AFTER),
                                                status == 200 ? ByteBufUtil.getBytes(message.content()) : null));
                                    }
                                    @Override public void channelInactive(ChannelHandlerContext ctx) {
                                        response.completeExceptionally(new IOException("Skin host closed the connection"));
                                        ctx.fireChannelInactive();
                                    }
                                    @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable error) {
                                        response.completeExceptionally(error);
                                        ctx.close();
                                    }
                                });
                    }
                }).connect(new InetSocketAddress(address, port)); // Dial the checked address, while retaining the original TLS host.
        try (var registration = scope.onCancel(() -> connection.channel().close())) {
            connection.addListener(future -> {
                if (!future.isSuccess()) { response.completeExceptionally(future.cause()); return; }
                String path = uri.getRawPath();
                if (path == null || path.isEmpty()) path = "/";
                if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                var request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, path);
                request.headers().set(HttpHeaderNames.HOST, host).set(HttpHeaderNames.ACCEPT, accept)
                        .set(HttpHeaderNames.USER_AGENT, "SparkFix/Minecraft").set(HttpHeaderNames.CONNECTION, "close");
                connection.channel().writeAndFlush(request).addListener(written -> {
                    if (!written.isSuccess()) response.completeExceptionally(written.cause());
                });
            });
            return scope.await(response, TIMEOUT_MS);
        } finally {
            connection.channel().close();
        }
    }
}
