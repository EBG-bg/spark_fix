package dev.codex.spark_fix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import java.io.IOException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;
import java.nio.file.SimpleFileVisitor;
import static dev.codex.spark_fix.CollectedPlayerStore.Server;

/** Portable address-to-folder table. Disk-thread writes publish an immutable lookup to the client and skin workers. */
final class CollectedServerIndex {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path root;
    private record Binding(Server server, String folder, List<String> aliases, List<String> archiveFolders) { }
    private record Table(int format, String lastServer, List<Binding> servers) { }
    private record Header(Server server) { }
    private record Discovered(Server server, String folder, long modified) { }
    private record LinkUndo(String token, long atMillis, Table before, Table after, String archiveFingerprint) { }
    record LinkUndoAction(String token, long atMillis, boolean available, String errorCode) { }
    private Table table;
    private record Routes(Map<String, Binding> bindings, Map<String, List<Path>> directories) { }
    private volatile Routes routes = new Routes(Map.of(), Map.of());

    CollectedServerIndex(Path root) { this.root = root; }
    Path directory(Server server) {
        Binding b = routes.bindings().get(server.key());
        return root.resolve(b == null ? server.folderName() : b.folder());
    }
    List<Path> directories(Server server) {
        List<Path> saved = routes.directories().get(server.key());
        return saved == null ? List.of(root.resolve(server.folderName())) : saved;
    }
    private List<Path> directories(Binding binding) {
        var folders = new LinkedHashSet<String>();
        folders.add(binding.folder());
        if (binding.archiveFolders() != null) folders.addAll(binding.archiveFolders());
        for (String alias : binding.aliases()) {
            try {
                String aliasFolder = serverForAddress(alias).folderName();
                if (!aliasFolder.isBlank()) folders.add(aliasFolder);
            } catch (IOException ignored) { }
        }
        return folders.stream().map(root::resolve).toList();
    }
    Server identity(Server server) {
        Binding b = routes.bindings().get(server.key());
        return b != null && !b.server().key().equals(server.key()) ? b.server() : server;
    }
    boolean sameServer(Server a, Server b) { return a != null && b != null && identity(a).key().equals(identity(b).key()); }
    Server preferred() {
        var b = table.lastServer() == null ? null : routes.bindings().get(table.lastServer());
        return b != null ? b.server() : table.servers().size() == 1 ? table.servers().getFirst().server() : null;
    }
    List<Server> servers() { return table.servers().stream().map(Binding::server).toList(); }

    synchronized void refresh() throws IOException {
        table = null;
        load();
    }
    synchronized void invalidate() { table = null; routes = new Routes(Map.of(), Map.of()); }

    synchronized void load() throws IOException {
        if (table != null) return;
        Path file = root.resolve("servers.json");
        Table saved = null;
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file)) { saved = JSON.fromJson(reader, Table.class); }
            catch (JsonParseException invalid) { throw new IOException("Invalid servers.json", invalid); }
            if (saved == null || saved.format() != 1 || saved.servers() == null) throw new IOException("Unsupported collection server table");
        }
        var entries = new LinkedHashMap<String, Binding>();
        if (saved != null) for (Binding b : saved.servers()) {
            if (b == null) throw new IOException("Invalid collection server table entry");
            Binding normalized = normalize(b);
            validate(normalized);
            if (entries.put(normalized.server().key(), normalized) != null) throw new IOException("Duplicate collected address: " + normalized.server().key());
        }
        var discovered = discoverArchives();
        discovered.sort(Comparator.comparingInt((Discovered d) -> Path.of(d.folder()).getNameCount())
                .thenComparing(Comparator.comparingLong(Discovered::modified).reversed()).thenComparing(Discovered::folder));
        for (Discovered copy : discovered) {
            // If a user copied another server's players.json into a folder that already
            // belongs to a bound server (or one of its linked aliases / subfolders),
            // attach that archive folder to the owning binding instead of conflicting.
            Binding owner = bindingOwningFolder(entries.values(), copy.folder());
            Binding group = owner != null ? owner : bindingFor(entries.values(), copy.server().key());
            if (group == null) {
                group = new Binding(copy.server(), copy.folder(), List.of(), List.of());
            } else {
                var aliases = new LinkedHashSet<>(group.aliases());
                if (owner == null && !group.server().key().equals(copy.server().key())
                        && !isAlias(group, copy.server().key())) {
                    aliases.add(copy.server().address());
                }
                var folders = new LinkedHashSet<>(group.archiveFolders());
                String primary = group.folder();
                if (!primary.equals(copy.folder())) {
                    if (!Files.isDirectory(root.resolve(primary)) && group.server().key().equals(copy.server().key())) {
                        primary = copy.folder();
                    } else folders.add(copy.folder());
                }
                folders.remove(primary);
                group = new Binding(group.server(), primary, List.copyOf(aliases), List.copyOf(folders));
            }
            entries.put(group.server().key(), group);
        }
        Table next = new Table(1, saved == null ? null : saved.lastServer(), List.copyOf(entries.values()));
        publish(next, !next.equals(saved) && !entries.isEmpty());
    }

    private List<Discovered> discoverArchives() throws IOException {
        if (Files.notExists(root)) return new ArrayList<>();
        if (!Files.isDirectory(root)) throw new IOException("Collection root is not an accessible directory: " + root);
        var files = new LinkedHashMap<Path, Path>();
        var links = new ArrayList<Path>();
        walk(root, false, files, links);
        for (Path link : links) {
            var linkedFiles = new LinkedHashMap<Path, Path>();
            try {
                walk(link, true, linkedFiles, new ArrayList<>());
                linkedFiles.forEach(files::putIfAbsent);
            } catch (FileSystemLoopException loop) {
                SparkFixClient.LOGGER.warn("Skipping cyclic collected archive link {}", link, loop);
            } catch (IOException failure) {
                SparkFixClient.LOGGER.warn("Could not scan linked collected archive {}", link, failure);
            }
        }
        var discovered = new ArrayList<Discovered>();
        for (Path players : files.values()) {
            try (var reader = Files.newBufferedReader(players)) {
                Header header = JSON.fromJson(reader, Header.class);
                if (header == null || header.server() == null) {
                    SparkFixClient.LOGGER.warn("Skipping collected archive without server identity: {}", players);
                    continue;
                }
                Path directory = players.toAbsolutePath().normalize().getParent();
                String relative = root.toAbsolutePath().normalize().relativize(directory)
                        .toString().replace('\\', '/');
                discovered.add(new Discovered(header.server(), relative.isEmpty() ? "." : relative,
                        Files.getLastModifiedTime(players).toMillis()));
            } catch (JsonParseException | IOException invalid) {
                SparkFixClient.LOGGER.warn("Skipping unreadable collected archive header: {}", players, invalid);
            }
        }
        return discovered;
    }

    private void walk(Path directory, boolean followLinks, Map<Path, Path> players, List<Path> links)
            throws IOException {
        var options = followLinks ? EnumSet.of(FileVisitOption.FOLLOW_LINKS) : EnumSet.<FileVisitOption>noneOf(FileVisitOption.class);
        Files.walkFileTree(directory, options, 32, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isSymbolicLink() && !followLinks && Files.isDirectory(file)) links.add(file);
                if ((attributes.isRegularFile() || attributes.isSymbolicLink() && Files.isRegularFile(file))
                        && file.getFileName().toString().equals("players.json")) {
                    Path key = file.toAbsolutePath().normalize();
                    players.putIfAbsent(key, file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
                if (file.toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize())) throw failure;
                SparkFixClient.LOGGER.warn("Skipping unreadable collected archive path {}", file, failure);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path file, IOException failure) throws IOException {
                return failure == null ? FileVisitResult.CONTINUE : visitFileFailed(file, failure);
            }
        });
    }

    synchronized void remember(Server server, boolean select) throws IOException {
        server = identity(server);
        Binding old = routes.bindings().get(server.key());
        String last = select ? server.key() : table.lastServer();
        if (old != null && old.server().equals(server) && Objects.equals(last, table.lastServer())) return;
        var entries = new ArrayList<>(table.servers());
        var next = new Binding(server, old == null ? server.folderName() : old.folder(),
                old == null ? List.of() : old.aliases(), old == null ? List.of() : old.archiveFolders());
        if (old == null) entries.add(next); else entries.set(entries.indexOf(old), next);
        publish(new Table(1, last, List.copyOf(entries)), true);
    }

    synchronized void link(Server collection, Server alias) throws IOException {
        load();
        Binding binding = routes.bindings().get(collection.key());
        if (binding == null || !binding.server().key().equals(collection.key())) {
            throw new IOException("The target collection is no longer available");
        }
        Binding occupied = routes.bindings().get(alias.key());
        var servers = new ArrayList<>(table.servers());
        if (alias.key().equals(binding.server().key())) return;
        if (occupied == binding) return;

        Binding updated;
        if (occupied == null) {
            var aliases = new ArrayList<>(binding.aliases());
            aliases.add(alias.address());
            var folders = new LinkedHashSet<>(binding.archiveFolders());
            String aliasFolder = alias.folderName();
            if (!aliasFolder.equals(binding.folder()) && !folderClaimedByOther(servers, binding, aliasFolder)) {
                folders.add(aliasFolder);
            }
            updated = new Binding(binding.server(), binding.folder(), List.copyOf(aliases), List.copyOf(folders));
        } else {
            updated = mergeBindings(binding, occupied);
            servers.remove(occupied);
        }
        int index = servers.indexOf(binding);
        if (index < 0) throw new IOException("The target collection is no longer available");
        servers.set(index, updated);
        Table next = new Table(1, binding.server().key(), List.copyOf(servers));
        LinkUndo undo = new LinkUndo(UUID.randomUUID().toString(), System.currentTimeMillis(), table, next, linkFingerprint());
        CollectedPlayerStore.write(root.resolve(".server-link-undo.json"), JSON.toJson(undo).getBytes(StandardCharsets.UTF_8));
        publish(next, true);
    }

    private String linkFingerprint() throws IOException {
        return CollectionFiles.fingerprint(root, Set.of("servers.json", ".server-link-undo.json"));
    }
    private LinkUndo readLinkUndo() throws IOException {
        Path file = root.resolve(".server-link-undo.json");
        if (Files.notExists(file)) return null;
        if (Files.size(file) > CollectionFiles.MAX_FILE) throw new CollectionOperationException("UNDO_INVALID");
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            LinkUndo undo = JSON.fromJson(input, LinkUndo.class);
            if (undo == null || undo.token() == null || undo.before() == null || undo.after() == null
                    || undo.before().servers() == null || undo.after().servers() == null || undo.archiveFingerprint() == null)
                throw new CollectionOperationException("UNDO_INVALID");
            return undo;
        } catch (JsonParseException invalid) { throw new CollectionOperationException("UNDO_INVALID"); }
    }
    synchronized LinkUndoAction serverLinkUndo() throws IOException {
        load();
        LinkUndo undo = readLinkUndo();
        if (undo == null) return null;
        boolean available = table.equals(undo.after()) && linkFingerprint().equals(undo.archiveFingerprint());
        return new LinkUndoAction(undo.token(), undo.atMillis(), available, available ? null : "UNDO_CONFLICT");
    }
    synchronized void undoServerLink(String token) throws IOException {
        load();
        LinkUndo undo = readLinkUndo();
        if (undo == null || !undo.token().equals(token)) throw new CollectionOperationException("UNDO_EXPIRED");
        if (!table.equals(undo.after()) || !linkFingerprint().equals(undo.archiveFingerprint()))
            throw new CollectionOperationException("UNDO_CONFLICT");
        publish(undo.before(), true);
        try { Files.deleteIfExists(root.resolve(".server-link-undo.json")); }
        catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Server unlink committed; spent undo entry retained", cleanup); }
    }

    /** Called on a private staging tree before the incoming folders are copied into it. */
    synchronized Map<String, Server> importPortable(Path source, java.util.function.UnaryOperator<String> destination,
            List<CollectionArchiveTransfer.Conflict> conflicts) throws IOException {
        load();
        var incoming = new CollectedServerIndex(source);
        incoming.load();
        var entries = new ArrayList<>(table.servers());
        var targets = new HashMap<String, Server>();
        for (Binding imported : incoming.table.servers()) {
            Binding owner = bindingFor(entries, imported.server().key());
            if (owner == null) for (String alias : imported.aliases()) {
                owner = bindingFor(entries, key(alias));
                if (owner != null) break;
            }
            var importedFolders = new ArrayList<String>();
            for (String folder : allFolders(imported)) {
                Path absolute = source.toAbsolutePath().normalize().resolve(folder).normalize();
                String relative = source.toAbsolutePath().normalize().relativize(absolute).toString().replace('\\', '/');
                importedFolders.add(destination.apply(relative));
            }
            var aliases = new LinkedHashSet<String>();
            if (owner != null) aliases.addAll(owner.aliases());
            Server identity = owner == null ? imported.server() : owner.server();
            var addresses = new ArrayList<>(imported.aliases());
            addresses.add(imported.server().address());
            for (String address : addresses) {
                if (key(address).equals(identity.key())) continue;
                Binding occupied = bindingFor(entries, key(address));
                if (occupied != null && occupied != owner) {
                    conflicts.add(new CollectionArchiveTransfer.Conflict("SERVER_ALIAS", address, "KEEP_LOCAL_BINDING"));
                } else aliases.add(address);
            }
            String primary = owner == null ? importedFolders.removeFirst() : owner.folder();
            var folders = new LinkedHashSet<String>();
            if (owner != null) folders.addAll(owner.archiveFolders());
            folders.addAll(importedFolders);
            folders.remove(primary);
            Binding next = new Binding(identity, primary, List.copyOf(aliases), List.copyOf(folders));
            if (owner == null) entries.add(next); else entries.set(entries.indexOf(owner), next);
            targets.put(imported.server().key(), identity);
            for (String alias : imported.aliases()) targets.put(key(alias), identity);
            for (String folder : allFolders(imported))
                targets.put(source.resolve(folder).toAbsolutePath().normalize().toString(), identity);
        }
        publish(new Table(1, table.lastServer() == null ? incoming.table.lastServer() : table.lastServer(),
                List.copyOf(entries)), true);
        return Map.copyOf(targets);
    }

    private void validate(Binding b) throws IOException {
        if (b == null || b.server() == null || b.aliases() == null || b.folder() == null || b.folder().isBlank()
                || (!b.folder().equals(".") && b.folder().endsWith(".")) || b.folder().endsWith(" ")
                || b.folder().chars().anyMatch(c -> c < 32 || ":<>|?*\"".indexOf(c) >= 0)
                || !key(b.server().address()).equals(b.server().key())) throw new IOException("Invalid collection folder or address");
        Path base = root.toAbsolutePath().normalize();
        Path relative = Path.of(b.folder());
        Path dir = base.resolve(relative).normalize();
        if (relative.isAbsolute() || !dir.startsWith(base)) throw new IOException("Collection folder is outside the archive: " + dir);
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dir))
            throw new IOException("Collection folder is not a directory: " + dir);
        for (String archiveFolder : b.archiveFolders()) {
            if (archiveFolder == null || archiveFolder.isBlank()) {
                throw new IOException("Invalid collection archive folder: " + archiveFolder);
            }
            Path archiveRelative = Path.of(archiveFolder);
            Path archive = base.resolve(archiveRelative).normalize();
            if (archiveFolder.equals(b.folder())
                    || archiveRelative.isAbsolute() || !archive.startsWith(base)) {
                throw new IOException("Invalid collection archive folder: " + archiveFolder);
            }
            if (Files.exists(archive, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(archive)) {
                throw new IOException("Collection folder is outside the archive: " + archive);
            }
        }
    }

    private static Server serverForAddress(String address) throws IOException {
        if (address == null || address.isBlank() || !ServerAddress.isValidAddress(address)) throw new IOException("Invalid collection address");
        return CollectPlayers.server(new ServerData(address, address, ServerData.Type.OTHER));
    }

    private static String key(String address) throws IOException {
        return serverForAddress(address).key();
    }
    private void publish(Table next, boolean write) throws IOException {
        Map<String, Binding> addresses = new HashMap<>();
        Set<String> folders = new HashSet<>();
        for (Binding b : next.servers()) {
            validate(b);
            if (addresses.putIfAbsent(b.server().key(), b) != null)
                throw new IOException("Conflicting collection binding: " + b.server().key());
            for (String folder : allFolders(b)) {
                if (!folders.add(folder.toLowerCase(Locale.ROOT))) throw new IOException("Conflicting collection folder: " + folder);
            }
            for (String alias : b.aliases()) {
                var other = addresses.putIfAbsent(key(alias), b);
                if (other != null && other != b) throw new IOException("Collection alias already bound: " + alias);
            }
        }
        if (write) CollectedPlayerStore.write(root.resolve("servers.json"), JSON.toJson(next).getBytes(StandardCharsets.UTF_8));
        var byServer = new HashMap<String, List<Path>>();
        for (Binding b : next.servers()) byServer.put(b.server().key(), directories(b));
        var archivePaths = new HashMap<String, List<Path>>();
        addresses.forEach((key, binding) -> archivePaths.put(key, byServer.get(binding.server().key())));
        // Publish paths and address routes together so skin workers cannot mix two index generations.
        routes = new Routes(Map.copyOf(addresses), Map.copyOf(archivePaths));
        table = next;
    }

    private Binding normalize(Binding binding) {
        return new Binding(binding.server(), binding.folder(), binding.aliases(),
                binding.archiveFolders() == null ? List.of() : binding.archiveFolders());
    }

    private static Binding mergeBindings(Binding binding, Binding other) throws IOException {
        var aliases = new LinkedHashSet<>(binding.aliases());
        for (String address : other.aliases()) if (!key(address).equals(binding.server().key())) aliases.add(address);
        aliases.add(other.server().address());
        var folders = new LinkedHashSet<>(binding.archiveFolders());
        folders.addAll(allFolders(other));
        folders.remove(binding.folder());
        return new Binding(binding.server(), binding.folder(), List.copyOf(aliases), List.copyOf(folders));
    }

    private static List<String> allFolders(Binding binding) {
        var folders = new LinkedHashSet<String>();
        folders.add(binding.folder());
        folders.addAll(binding.archiveFolders());
        return List.copyOf(folders);
    }

    private Binding bindingOwningFolder(Collection<Binding> bindings, String folder) {
        String needle = folder.toLowerCase(Locale.ROOT);
        Binding prefixMatch = null;
        int longestPrefix = -1;
        for (Binding binding : bindings) {
            for (String candidate : ownedFolders(binding)) {
                String lower = candidate.toLowerCase(Locale.ROOT);
                if (needle.equals(lower)) return binding;
                if (!lower.equals(".") && needle.startsWith(lower + "/") && lower.length() > longestPrefix) {
                    longestPrefix = lower.length();
                    prefixMatch = binding;
                }
            }
        }
        return prefixMatch;
    }

    private static boolean folderClaimedByOther(Collection<Binding> bindings, Binding self, String folder) {
        String needle = folder.toLowerCase(Locale.ROOT);
        for (Binding binding : bindings) {
            if (binding == self) continue;
            for (String existing : allFolders(binding)) {
                if (existing.toLowerCase(Locale.ROOT).equals(needle)) return true;
            }
        }
        return false;
    }

    private static List<String> ownedFolders(Binding binding) {
        var folders = new LinkedHashSet<>(allFolders(binding));
        for (String alias : binding.aliases()) {
            try {
                folders.add(serverForAddress(alias).folderName());
            } catch (IOException ignored) { }
        }
        return List.copyOf(folders);
    }

    private Binding bindingFor(Collection<Binding> bindings, String identity) throws IOException {
        for (Binding binding : bindings) if (binding.server().key().equals(identity) || isAlias(binding, identity)) return binding;
        return null;
    }

    private boolean isAlias(Binding binding, String identity) throws IOException {
        for (String alias : binding.aliases()) if (key(alias).equals(identity)) return true;
        return false;
    }
}
