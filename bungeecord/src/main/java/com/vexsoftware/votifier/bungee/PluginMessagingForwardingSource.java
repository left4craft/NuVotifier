package com.vexsoftware.votifier.bungee;

import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.support.forwarding.AbstractPluginMessagingForwardingSource;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

public class PluginMessagingForwardingSource extends AbstractPluginMessagingForwardingSource implements Listener {

    public PluginMessagingForwardingSource(String channel, ServerFilter serverFilter, NuVotifier nuVotifier, VoteCache cache, int dumpRate) {
        super(channel, serverFilter, nuVotifier, cache, dumpRate);
        nuVotifier.getChannelGuard().block(channel);
        ProxyServer.getInstance().getPluginManager().registerListener(nuVotifier, this);
    }

    protected PluginMessagingForwardingSource(String channel, NuVotifier nuVotifier, VoteCache voteCache, int dumpRate) {
        super(channel, nuVotifier, voteCache, dumpRate);
        nuVotifier.getChannelGuard().block(channel);
        ProxyServer.getInstance().getPluginManager().registerListener(nuVotifier, this);
    }

    @Override
    protected void unregisterListeners() {
        ProxyServer.getInstance().getPluginManager().unregisterListener(this);
    }

    @EventHandler
    public void onServerConnected(final ServerConnectedEvent e) { //Attempt to resend any votes that were previously cached.
        BackendServer server = new BungeeBackendServer(e.getServer().getInfo());
        onServerConnect(server);
        handlePlayerSwitch(server, e.getPlayer().getName()); // Left from when votes only went to the joined server.
    }
}
