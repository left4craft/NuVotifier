package com.vexsoftware.votifier.bungee;

import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps players from sending their own votes to the backend servers over a forwarding channel. A channel stays blocked
 * once it has been used, because the backend servers keep listening to it while forwarding is reloaded or broken.
 * Public, because BungeeCord cannot call the handler otherwise.
 */
public class ForwardingChannelGuard implements Listener {
    private final Set<String> channels = ConcurrentHashMap.newKeySet();

    ForwardingChannelGuard() {
    }

    void block(String channel) {
        channels.add(channel);
    }

    @EventHandler
    public void onPluginMessage(PluginMessageEvent e) {
        if (channels.contains(e.getTag())) e.setCancelled(true);
    }
}
