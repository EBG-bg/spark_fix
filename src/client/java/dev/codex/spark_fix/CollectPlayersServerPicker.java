// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;

/** Vanilla saved servers, LAN discovery, server management and address input. */
public final class CollectPlayersServerPicker extends JoinMultiplayerScreen {
    private final CollectPlayersServersScreen collection;

    CollectPlayersServerPicker(CollectPlayersServersScreen collection) {
        super(collection);
        this.collection = collection;
    }

    @Override public void join(ServerData server) { collection.choose(server, false, false); }

    @Override public void onClose() {
        collection.cancelLink();
        super.onClose();
    }

    public void chooseAddress(ServerData server) { collection.choose(server, true, true); }

    public void refreshForCollection() { minecraft.setScreenAndShow(new CollectPlayersServerPicker(collection)); }
}
