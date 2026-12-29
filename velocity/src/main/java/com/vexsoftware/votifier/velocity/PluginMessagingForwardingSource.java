package com.vexsoftware.votifier.velocity;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.support.forwarding.AbstractPluginMessagingForwardingSource;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;

public class PluginMessagingForwardingSource extends AbstractPluginMessagingForwardingSource {

    private final VotifierPlugin plugin;

    public PluginMessagingForwardingSource(String channel, ServerFilter serverFilter, VotifierPlugin plugin, VoteCache cache, int dumpRate) {
        super(channel, serverFilter, plugin, cache, dumpRate);
        this.plugin = plugin;
        plugin.openForwardingChannel(channel);
        plugin.getServer().getEventManager().register(plugin, this);
    }

    @Subscribe
    public void onServerConnected(final ServerConnectedEvent e) { //Attempt to resend any votes that were previously cached.
        BackendServer server = new VelocityBackendServer(plugin.getServer(), e.getServer());
        onServerConnect(server);
        handlePlayerSwitch(server, e.getPlayer().getUsername()); // Left from when votes only went to the joined server.
    }

    @Override
    protected void unregisterListeners() {
        plugin.getServer().getEventManager().unregisterListener(plugin, this);
    }
}
