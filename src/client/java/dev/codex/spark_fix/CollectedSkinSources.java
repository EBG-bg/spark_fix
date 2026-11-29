package dev.codex.spark_fix;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.world.entity.player.PlayerModelType;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Only confirmed image sources, bound to pixels; never stores credentials or guesses an account. */
final class CollectedSkinSources {
    static final String FILE = "skin-sources.json";
    record Source(String playerKey, String pixelHash, String byteHash, String url, PlayerModelType model, long at) {
        Source {
            Objects.requireNonNull(playerKey);
            if (pixelHash == null || !pixelHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid source hash");
            if (byteHash != null && !byteHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid source digest");
            if (url != null && !url.equals(publicUrl(url))) throw new IllegalArgumentException("Nonportable skin URL");
        }
    }
    private CollectedSkinSources() { }
    static String publicUrl(String value) {
        if (value == null || value.length() > 2048) return null;
        try {
            URI uri = URI.create(value);
            return uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && CollectedSkinDownload.supported(uri) ? uri.toString() : null;
        } catch (IllegalArgumentException invalid) { return null; }
    }
    static void remember(CollectedPlayerStore store, Server server, Player player, boolean skull,
                         byte[] png, String url, PlayerModelType model) throws IOException {
        // A current binding describes images in this physical folder only; importing another
        // folder must not manufacture a missing current image in the local folder.
        var all = CollectionSidecar.readFile(store.directory(server).resolve(FILE), Source.class);
        Source source = new Source(player.key(), CollectedSkinHistory.pixelHash(png), CollectionIntegrity.bytesHash(png), publicUrl(url), model, System.currentTimeMillis());
        Source old = CollectionSidecar.read(store, server, FILE, Source.class).get("hash/" + player.key() + "/" + source.pixelHash());
        if (source.url() == null && old != null) source = new Source(source.playerKey(), source.pixelHash(), source.byteHash(), old.url(), model, source.at());
        all.put("current/" + player.key() + "/" + (skull ? "skull" : "skin"), source);
        all.put("hash/" + player.key() + "/" + source.pixelHash(), source);
        CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }
    static Source current(Path folder, String player, boolean skull) throws IOException {
        return CollectionSidecar.readFile(folder.resolve(FILE), Source.class).get("current/" + player + "/" + (skull ? "skull" : "skin"));
    }
}
