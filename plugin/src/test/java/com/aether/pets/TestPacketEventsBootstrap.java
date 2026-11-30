package com.aether.pets;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;

/**
 * Minimal offline PacketEventsAPI stub for unit tests so PacketEvents' MappingHelper can
 * decompress entity type and metadata registries without a running Paper server.
 */
final class TestPacketEventsBootstrap {

    private static volatile boolean initialized;

    private TestPacketEventsBootstrap() {
    }

    static synchronized void ensureLoaded() {
        if (initialized || PacketEvents.getAPI() != null) {
            initialized = true;
            return;
        }

        PacketEventsSettings settings = new PacketEventsSettings()
            .checkForUpdates(false)
            .bStats(false);

        ServerManager serverManager = new ServerManager() {
            @Override
            public ServerVersion getVersion() {
                return ServerVersion.V_1_21_4;
            }

            @Override
            public Object getRegistryCacheKey(com.github.retrooper.packetevents.protocol.player.User user, ClientVersion version) {
                return ServerVersion.V_1_21_4;
            }
        };

        NettyManager nettyManager = new io.github.retrooper.packetevents.netty.NettyManagerImpl();

        PacketEvents.setAPI(new PacketEventsAPI<>() {
            @Override public PacketEventsSettings getSettings() { return settings; }
            @Override public void load() {}
            @Override public boolean isLoaded() { return true; }
            @Override public void init() {}
            @Override public boolean isInitialized() { return true; }
            @Override public void terminate() {}
            @Override public boolean isTerminated() { return false; }
            @Override public Object getPlugin() { return null; }
            @Override public ServerManager getServerManager() { return serverManager; }
            @Override public ProtocolManager getProtocolManager() { return null; }
            @Override public PlayerManager getPlayerManager() { return null; }
            @Override public NettyManager getNettyManager() { return nettyManager; }
            @Override public ChannelInjector getInjector() { return null; }
        });

        initialized = true;
    }
}
