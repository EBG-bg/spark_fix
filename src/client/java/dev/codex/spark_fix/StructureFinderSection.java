// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Immutable section contents with lazy, shared derived data. Never wraps live palette storage. */
final class StructureFinderSection {
    private static final AtomicLong IDENTITIES = new AtomicLong();
    final long identity = IDENTITIES.incrementAndGet();
    final PalettedContainer<BlockState> states;
    private volatile Map<Block, Integer> counts;
    private volatile byte[] signature;
    private volatile Index index;
    private volatile TriggerPositions triggers;
    private final AtomicInteger reads = new AtomicInteger();
    private final ExpansionBudget expansionBudget;
    private final Object indexLock = new Object();
    private boolean expanding;
    private volatile boolean expansionDisabled;
    private volatile int blockedGeneration = -1;

    StructureFinderSection(PalettedContainer<BlockState> states, ExpansionBudget expansionBudget) {
        this.states = states;
        this.expansionBudget = expansionBudget;
    }

    Map<Block, Integer> counts() {
        Map<Block, Integer> cached = counts;
        if (cached != null) return cached;
        synchronized (this) {
            if (counts != null) return counts;
            var result = new IdentityHashMap<Block, Integer>();
            if (states != null) states.count((state, count) -> result.merge(state.getBlock(), count, Integer::sum));
            counts = Map.copyOf(result);
            return counts;
        }
    }

    StructureFinderScanFilter.Positions triggers(StructureFinderScanFilter filter) {
        TriggerPositions cached = triggers;
        if (cached != null && cached.selection == filter.selectionIdentity) return cached.positions;
        Index decoded = index;
        if (decoded == null) return null;
        var positions = filter.positions(decoded.positions);
        rememberTriggers(filter, positions);
        return positions;
    }

    StructureFinderScanFilter.Positions expandTriggers(StructureFinderScanFilter filter) {
        if (canExpand()) index();
        return triggers(filter);
    }

    void rememberTriggers(StructureFinderScanFilter filter, StructureFinderScanFilter.Positions positions) {
        triggers = new TriggerPositions(filter.selectionIdentity, positions);
    }

    byte[] signature() {
        byte[] cached = signature;
        if (cached != null) return cached;
        synchronized (this) { return computeSignature(); }
    }

    private byte[] computeSignature() {
        if (signature != null) return signature;
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeBoolean(states != null);
            if (states != null) states.write(buffer);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(buffer.nioBuffer());
            return signature = digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally { buffer.release(); }
    }

    Block blockAt(int x, int y, int z) {
        if (states == null) return Blocks.AIR;
        Index cached = index;
        if (cached == null && canExpand() && (reads.get() >= 128 || reads.incrementAndGet() >= 128)) cached = index();
        return cached == null ? states.get(x & 15, y & 15, z & 15).getBlock()
                : cached.blocks[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
    }

    /** One 16-bit X row; callers handle section boundaries explicitly. */
    int row(List<Block> accepted, int y, int z) {
        if (states == null) return 0; // Template samples never accept air.
        Index cached = index;
        if (cached == null && canExpand()) cached = index();
        int offset = ((y & 15) << 8) | ((z & 15) << 4);
        int bits = 0;
        if (cached != null) {
            for (Block block : accepted) {
                long[] positions = cached.positions.get(block);
                if (positions != null) bits |= (int) (positions[offset >>> 6] >>> (offset & 63)) & 0xffff;
            }
        } else {
            for (int x = 0; x < 16; x++) if (accepted.contains(states.get(x, y & 15, z & 15).getBlock())) bits |= 1 << x;
        }
        return bits;
    }

    private boolean canExpand() {
        return !expansionDisabled && blockedGeneration != expansionBudget.generation;
    }

    /** Old workers may keep using the immutable palette, but cannot retain an expansion slot. */
    void retire() {
        synchronized (indexLock) {
            expansionDisabled = true;
            if (index != null) {
                index = null;
                expansionBudget.release();
            }
        }
    }

    private Index index() {
        if (index != null || states == null || expansionDisabled) return index;
        // Bound expanded storage per chunk, including unusually diverse modded palettes.
        if (counts().size() > 64) { expansionDisabled = true; return null; }
        synchronized (indexLock) {
            if (index != null || expansionDisabled || expanding) return index;
            int generation = expansionBudget.generation;
            if (!expansionBudget.acquire()) { blockedGeneration = generation; return null; }
            expanding = true;
        }
        long started = System.nanoTime();
        Index decoded = null;
        try {
            Block[] blocks = new Block[4096];
            var positions = new IdentityHashMap<Block, long[]>();
            for (int i = 0; i < blocks.length; i++) {
                Block block = states.get(i & 15, i >> 8, i >> 4 & 15).getBlock();
                blocks[i] = block;
                positions.computeIfAbsent(block, ignored -> new long[64])[i >>> 6] |= 1L << (i & 63);
            }
            return decoded = new Index(blocks, positions);
        } finally {
            // Decoding never holds the lifecycle lock: invalidating a live chunk
            // on the client thread must not wait for a worker's 4096-block decode.
            synchronized (indexLock) {
                expanding = false;
                if (decoded != null && !expansionDisabled) index = decoded;
                else expansionBudget.release();
            }
            RuntimeMetrics.record("structure.section_decode", started, decoded == null);
        }
    }

    static final class ExpansionBudget {
        private int retained;
        volatile int generation;
        synchronized boolean acquire() {
            if (retained >= 4) return false;
            retained++;
            return true;
        }
        synchronized void release() { retained--; generation++; }
    }

    private record Index(Block[] blocks, Map<Block, long[]> positions) { }
    private record TriggerPositions(Object selection, StructureFinderScanFilter.Positions positions) { }
}
