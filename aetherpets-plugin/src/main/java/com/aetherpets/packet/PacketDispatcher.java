package com.aetherpets.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * High-throughput PacketEvents dispatcher supporting:
 * <ul>
 *     <li>Version-bucketed pre-serialized zero-copy {@code ByteBuf} fan-out via {@code retainedDuplicate()}.</li>
 *     <li>Atomic MC 1.19.4+ {@link WrapperPlayServerBundle} framing to eliminate spawn/teleport flicker.</li>
 *     <li>Per-shard frame-end coalesced flushing so each viewer executes at most one {@code flushPackets()} per frame.</li>
 * </ul>
 */
public final class PacketDispatcher {

    public static final WrapperPlayServerBundle BUNDLE_DELIMITER = new WrapperPlayServerBundle();

    private final ThreadLocal<FrameBuffer> activeFrame = new ThreadLocal<>();

    public void beginFrame(FrameBuffer buffer) {
        activeFrame.set(buffer);
    }

    public int endFrame() {
        FrameBuffer buffer = activeFrame.get();
        activeFrame.remove();
        return buffer != null ? buffer.flushAll() : 0;
    }

    public void writeOrSend(User user, PacketWrapper<?> packet) {
        if (user == null || packet == null) {
            return;
        }
        FrameBuffer buffer = activeFrame.get();
        if (buffer != null) {
            user.writePacket(packet);
            buffer.markDirty(user);
        } else {
            user.sendPacket(packet);
        }
    }

    public void writeOrSendBatch(User user, List<PacketWrapper<?>> packets) {
        if (user == null || packets == null || packets.isEmpty()) {
            return;
        }
        for (int i = 0, size = packets.size(); i < size; i++) {
            user.writePacket(packets.get(i));
        }
        markDirtyOrFlush(user);
    }

    /**
     * Writes a multi-packet sequence inside MC 1.19.4+ {@code BUNDLE_DELIMITER} markers so the client
     * applies spawn, metadata, equipment, nametag, and passengers atomically on one render frame.
     */
    public void writeAtomicBundle(User user, List<PacketWrapper<?>> packets) {
        if (user == null || packets == null || packets.isEmpty()) {
            return;
        }
        if (packets.size() <= 1 || !supportsBundle(user)) {
            writeOrSendBatch(user, packets);
            return;
        }

        int bundleStart = 0;
        // PlayerInfoUpdate must precede the bundle so the client registers the profile before SpawnEntity
        while (bundleStart < packets.size() && packets.get(bundleStart) instanceof WrapperPlayServerPlayerInfoUpdate) {
            user.writePacket(packets.get(bundleStart));
            bundleStart++;
        }

        int bundledCount = packets.size() - bundleStart;
        if (bundledCount > 1) {
            user.writePacket(BUNDLE_DELIMITER);
            for (int i = bundleStart; i < packets.size(); i++) {
                user.writePacket(packets.get(i));
            }
            user.writePacket(BUNDLE_DELIMITER);
        } else if (bundledCount == 1) {
            user.writePacket(packets.get(bundleStart));
        }
        markDirtyOrFlush(user);
    }

    public void broadcastAtomicBundle(Collection<User> users, List<PacketWrapper<?>> packets) {
        if (users.isEmpty() || packets.isEmpty()) {
            return;
        }
        if (packets.size() == 1) {
            broadcastSharedPacket(users, packets.get(0));
            return;
        }
        for (User user : users) {
            if (user != null && supportsBundle(user)) {
                user.writePacket(BUNDLE_DELIMITER);
            }
        }
        broadcastSharedBatch(users, packets);
        for (User user : users) {
            if (user != null && supportsBundle(user)) {
                user.writePacket(BUNDLE_DELIMITER);
                markDirtyOrFlush(user);
            }
        }
    }

    /**
     * Broadcasts one shared packet across all viewers, encoding once per {@link ClientVersion} bucket
     * and fanning out zero-copy {@code retainedDuplicate()} ByteBuf slices when 3+ viewers exist.
     */
    public void broadcastSharedPacket(Collection<User> users, PacketWrapper<?> packet) {
        if (users.isEmpty() || packet == null) {
            return;
        }
        if (users.size() <= 2) {
            for (User user : users) {
                writeOrSend(user, packet);
            }
            return;
        }

        FrameBuffer frame = activeFrame.get();
        FrameBuffer buckets = frame != null ? frame : new FrameBuffer();
        buckets.bucketUsers(users);
        try {
            List<ClientVersion> usedVersions = buckets.usedVersions;
            for (int v = 0, vSize = usedVersions.size(); v < vSize; v++) {
                ArrayList<User> bucket = buckets.versionBuckets.get(usedVersions.get(v));
                fanOutBucket(bucket, packet, frame);
            }
            if (frame != null) {
                frame.preSerializedCount++;
            }
        } finally {
            buckets.clearBuckets();
        }
    }

    public void broadcastSharedBatch(Collection<User> users, List<PacketWrapper<?>> packets) {
        if (users.isEmpty() || packets.isEmpty()) {
            return;
        }
        if (users.size() <= 2) {
            for (User user : users) {
                writeOrSendBatch(user, packets);
            }
            return;
        }

        FrameBuffer frame = activeFrame.get();
        FrameBuffer buckets = frame != null ? frame : new FrameBuffer();
        buckets.bucketUsers(users);
        try {
            List<ClientVersion> usedVersions = buckets.usedVersions;
            for (int p = 0, pSize = packets.size(); p < pSize; p++) {
                PacketWrapper<?> packet = packets.get(p);
                for (int v = 0, vSize = usedVersions.size(); v < vSize; v++) {
                    ArrayList<User> bucket = buckets.versionBuckets.get(usedVersions.get(v));
                    fanOutBucket(bucket, packet, frame);
                }
                if (frame != null) {
                    frame.preSerializedCount++;
                }
            }
        } finally {
            buckets.clearBuckets();
        }
    }

    private void fanOutBucket(ArrayList<User> bucket, PacketWrapper<?> packet, @Nullable FrameBuffer frame) {
        int size = bucket.size();
        if (size == 0) {
            return;
        }
        User rep = bucket.get(0);
        Object repChannel = rep.getChannel();
        if (size == 1 || repChannel == null) {
            for (int i = 0; i < size; i++) {
                writeDirect(bucket.get(i), packet, frame);
            }
            return;
        }

        Object[] rawBuffers = PacketEvents.getAPI().getProtocolManager().transformWrappers(packet, repChannel, true);
        try {
            for (Object rawBuf : rawBuffers) {
                if (rawBuf == null) {
                    continue;
                }
                for (int i = 0; i < size; i++) {
                    User target = bucket.get(i);
                    Object slice = ByteBufHelper.retainedDuplicate(rawBuf);
                    try {
                        target.writePacketSilently(slice);
                    } catch (Throwable t) {
                        ByteBufHelper.release(slice);
                        throw t;
                    }
                    if (frame != null) {
                        frame.markDirty(target);
                    }
                }
            }
        } finally {
            for (Object rawBuf : rawBuffers) {
                if (rawBuf != null && ByteBufHelper.refCnt(rawBuf) > 0) {
                    ByteBufHelper.release(rawBuf);
                }
            }
            packet.setBuffer(null);
            if (frame == null) {
                for (int i = 0; i < size; i++) {
                    bucket.get(i).flushPackets();
                }
            }
        }
    }

    private void writeDirect(User user, PacketWrapper<?> packet, @Nullable FrameBuffer frame) {
        if (frame != null) {
            user.writePacket(packet);
            frame.markDirty(user);
        } else {
            user.sendPacket(packet);
        }
    }

    private void markDirtyOrFlush(User user) {
        FrameBuffer buffer = activeFrame.get();
        if (buffer != null) {
            buffer.markDirty(user);
        } else {
            user.flushPackets();
        }
    }

    public static boolean supportsBundle(User user) {
        ClientVersion ver = user.getPacketVersion();
        return ver != null && ver.isNewerThanOrEquals(ClientVersion.V_1_19_4);
    }

    /**
     * Reusable per-shard scratch buffer coalescing Netty flushes once per viewer per tick and
     * grouping recipients by {@link ClientVersion} without per-tick allocations.
     */
    public static final class FrameBuffer {

        private final IdentityHashMap<User, Boolean> seen = new IdentityHashMap<>(64);
        private final ArrayList<User> dirtyUsers = new ArrayList<>(64);
        final EnumMap<ClientVersion, ArrayList<User>> versionBuckets = new EnumMap<>(ClientVersion.class);
        final ArrayList<ClientVersion> usedVersions = new ArrayList<>(4);
        long preSerializedCount;

        public void markDirty(User user) {
            if (user != null && seen.put(user, Boolean.TRUE) == null) {
                dirtyUsers.add(user);
            }
        }

        void bucketUsers(Collection<User> users) {
            clearBuckets();
            for (User user : users) {
                if (user == null) {
                    continue;
                }
                ClientVersion version = user.getPacketVersion();
                if (version == null) {
                    version = ClientVersion.V_1_21_4;
                }
                ArrayList<User> list = versionBuckets.get(version);
                if (list == null) {
                    list = new ArrayList<>(users.size());
                    versionBuckets.put(version, list);
                }
                if (list.isEmpty()) {
                    usedVersions.add(version);
                }
                list.add(user);
            }
        }

        void clearBuckets() {
            for (int i = 0, size = usedVersions.size(); i < size; i++) {
                versionBuckets.get(usedVersions.get(i)).clear();
            }
            usedVersions.clear();
        }

        public int pendingUsers() {
            return dirtyUsers.size();
        }

        public int lastBucketCount() {
            return usedVersions.size();
        }

        public long preSerializedCount() {
            return preSerializedCount;
        }

        public int flushAll() {
            int count = dirtyUsers.size();
            if (count == 0) {
                return 0;
            }
            for (int i = 0; i < count; i++) {
                dirtyUsers.get(i).flushPackets();
            }
            dirtyUsers.clear();
            seen.clear();
            return count;
        }
    }
}
