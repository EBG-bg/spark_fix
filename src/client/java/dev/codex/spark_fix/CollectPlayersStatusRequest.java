// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.Util;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Owns one vanilla status ping, including cancellation while vanilla is resolving the host. */
final class CollectPlayersStatusRequest {
    private final ServerStatusPinger pinger = new ServerStatusPinger();
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
    private volatile boolean closed;
    private volatile boolean failed;

    record Result(ServerStatus.Players players, Component motd, byte[] icon) {
        static Result from(ServerData server) {
            byte[] icon = server.getIconBytes();
            return new Result(server.players, server.motd,
                    icon != null && icon.length <= CollectedPlayerImages.MAX_PNG_BYTES ? icon.clone() : null);
        }
    }

    CollectPlayersStatusRequest(Minecraft client, ServerData server,
                                BiConsumer<CollectPlayersStatusRequest, Result> received) {
        ServerData data = new ServerData(server.name, server.ip, server.type());
        var eventLoop = EventLoopGroupHolder.remote(client.options.useNativeTransport());
        Util.nonCriticalIoPool().forName("spark_fix/player_status").execute(() -> {
            if (closed) return;
            try {
                pinger.pingServer(data, () -> { }, () -> {
                    Result snapshot = Result.from(data);
                    client.execute(() -> { if (!closed) received.accept(this, snapshot); });
                }, eventLoop);
            } catch (IOException | RuntimeException e) {
                failed = true;
                SparkFixClient.LOGGER.debug("Could not read Minecraft server status for {}", data.ip, e);
            } finally {
                if (closed) pinger.removeAll();
            }
        });
    }

    boolean tick() {
        if (failed || System.nanoTime() - deadline >= 0) return false;
        pinger.tick();
        return true;
    }

    void close() {
        closed = true;
        pinger.removeAll();
    }
}
