package com.vexsoftware.votifier.velocity;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.support.forwarding.AbstractPluginMessagingForwardingSource;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;

import java.util.Optional;

public final class OnlineForwardPluginMessagingForwardingSource extends AbstractPluginMessagingForwardingSource {

    private final String fallbackServer;
    private final VotifierPlugin plugin;

    public OnlineForwardPluginMessagingForwardingSource(String channel, ServerFilter serverFilter, VotifierPlugin plugin, VoteCache cache, String fallbackServer, int dumpRate) {
        super(channel, serverFilter, plugin, cache, dumpRate);
        this.fallbackServer = fallbackServer;
        this.plugin = plugin;
        plugin.openForwardingChannel(channel);
        plugin.getServer().getEventManager().register(plugin, this);
    }

    @Override
    protected void forwardVote(Vote v) {
        Optional<Player> p = plugin.getServer().getPlayer(v.getUsername());
        Optional<ServerConnection> sc = p.flatMap(Player::getCurrentServer);
        if (sc.isPresent() &&
                isAllowed(sc.get().getServerInfo().getName())
        ) {
            if (forwardSpecific(new VelocityBackendServer(plugin.getServer(), sc.get().getServer()), v)) {
                if (plugin.isDebug()) {
                    plugin.getPluginLogger().info("Successfully forwarded vote " + v + " to server " + sc.get().getServerInfo().getName());
                }
                return;
            }
        }

        Optional<RegisteredServer> fs = fallbackServer == null ?
                Optional.empty() :
                plugin.getServer().getServer(fallbackServer);
        // nowhere to fall back to, yet still not online. lets save this vote yet!
        // an excluded fallback counts as no fallback, the vote waits until the player joins an allowed server
        if (!fs.isPresent() || !isAllowed(fs.get().getServerInfo().getName()))
            attemptToAddToPlayerCache(v, v.getUsername());
        else if (!forwardSpecific(new VelocityBackendServer(plugin.getServer(), fs.get()), v))
            attemptToAddToCache(v, fs.get().getServerInfo().getName());
    }

    @Subscribe
    public void onServerConnected(final ServerConnectedEvent e) { //Attempt to resend any votes that were previously cached.
        BackendServer server = new VelocityBackendServer(plugin.getServer(), e.getServer());
        onServerConnect(server);
        handlePlayerSwitch(server, e.getPlayer().getUsername());
    }

    @Override
    protected void unregisterListeners() {
        plugin.getServer().getEventManager().unregisterListener(plugin, this);
    }
}
