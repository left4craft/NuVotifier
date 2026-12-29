package com.vexsoftware.votifier.velocity;

import com.google.inject.Inject;
import com.moandjiezana.toml.Toml;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyReloadEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.vexsoftware.votifier.VoteHandler;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.net.VotifierServerBootstrap;
import com.vexsoftware.votifier.net.VotifierSession;
import com.vexsoftware.votifier.net.protocol.v1crypto.RSAIO;
import com.vexsoftware.votifier.net.protocol.v1crypto.RSAKeygen;
import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.platform.LoggingAdapter;
import com.vexsoftware.votifier.platform.ProxyVotifierPlugin;
import com.vexsoftware.votifier.platform.scheduler.VotifierScheduler;
import com.vexsoftware.votifier.support.forwarding.ForwardingVoteSource;
import com.vexsoftware.votifier.support.forwarding.ReloadableVoteSource;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.FileVoteCache;
import com.vexsoftware.votifier.support.forwarding.cache.MemoryVoteCache;
import com.vexsoftware.votifier.support.forwarding.proxy.ProxyForwardingVoteSource;
import com.vexsoftware.votifier.util.ConfigErrors;
import com.vexsoftware.votifier.util.IOUtil;
import com.vexsoftware.votifier.util.KeyCreator;
import com.vexsoftware.votifier.util.TokenUtil;
import com.vexsoftware.votifier.velocity.cmd.NVReloadCmd;
import com.vexsoftware.votifier.velocity.cmd.TestVoteCmd;
import com.vexsoftware.votifier.velocity.event.VotifierEvent;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.Key;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Plugin(id = "nuvotifier", name = "NuVotifier", version = "@version@", authors = "Ichbinjoe",
        description = "Safe, smart, and secure Votifier server plugin")
public class VotifierPlugin implements VoteHandler, ProxyVotifierPlugin {

    @Inject
    public Logger logger;
    private LoggingAdapter loggingAdapter;

    @Inject
    @DataDirectory
    public Path configDir;

    @Inject
    public ProxyServer server;

    private VotifierScheduler scheduler;

    private synchronized boolean loadAndBind() {
        if (!load()) return false;
        // Not after a failed load, so votes from the meantime wait for the next one.
        voteSource.open(forwardingMethod);
        return true;
    }

    private boolean load() {
        // Load configuration.
        Toml config;
        try {
            config = loadConfig();
        } catch (IOException e) {
            throw new RuntimeException("Unable to load configuration.", e);
        }

        blockForwardingChannel(config);

        /*
         * Create RSA directory and keys if it does not exist; otherwise, read
         * keys.
         */
        File rsaDirectory = new File(configDir.toFile(), "rsa");
        try {
            if (!rsaDirectory.exists()) {
                if (!rsaDirectory.mkdir()) {
                    throw new RuntimeException("Unable to create the RSA key folder " + rsaDirectory);
                }
                keyPair = RSAKeygen.generate(2048);
                RSAIO.save(rsaDirectory, keyPair);
            } else {
                keyPair = RSAIO.load(rsaDirectory);
            }
        } catch (Exception ex) {
            logger.error("Error creating or reading RSA tokens", ex);
            return false;
        }

        if (config.contains("quiet"))
            debug = !config.getBoolean("quiet");
        else
            debug = config.getBoolean("debug", true);

        // Load Votifier tokens.
        Map<String, Object> websites = new HashMap<>();
        config.getTable("tokens").toMap().forEach((service, token) -> websites.put(unquote(service), token));
        tokens = Collections.unmodifiableMap(KeyCreator.createKeysFrom(websites, new SLF4JLogger(logger)));

        // Initialize the receiver.
        final String host = config.getString("host");
        final int port = Math.toIntExact(config.getLong("port"));
        if (!debug)
            logger.info("QUIET mode enabled!");

        final boolean disablev1 = config.getBoolean("disable-v1-protocol", false);
        if (disablev1) {
            logger.info("------------------------------------------------------------------------------");
            logger.info("Votifier protocol v1 parsing has been disabled. Most voting websites do not");
            logger.info("currently support the modern Votifier protocol in NuVotifier.");
            logger.info("------------------------------------------------------------------------------");
        }

        final boolean proxyProtocol = config.getBoolean("proxy-protocol", false);
        if (proxyProtocol) {
            logger.info("Expecting PROXY protocol headers on incoming vote connections. Only connections from a");
            logger.info("proxy or load balancer sending a PROXY protocol header (e.g. HAProxy with send-proxy)");
            logger.info("will be accepted.");
        }

        this.bootstrap = new VotifierServerBootstrap(host, port, this, disablev1, proxyProtocol);
        this.bootstrap.start(err -> {
        });

        Toml fwdCfg = config.getTable("forwarding");
        String fwdMethod = fwdCfg.getString("method", "none").toLowerCase();
        if ("none".equals(fwdMethod)) {
            getLogger().info("Method none selected for vote forwarding: Votes will not be forwarded to backend servers.");
        } else if ("pluginmessaging".equals(fwdMethod)) {
            Toml pmCfg = fwdCfg.getTable("pluginMessaging");
            String channel = pmCfg.getString("channel", "NuVotifier");
            String cacheMethod = pmCfg.getString("cache", "file").toLowerCase();
            int dumpRate = pmCfg.getLong("dumpRate", 5L).intValue();
            ServerFilter filter = new ServerFilter(
                    pmCfg.getList("excludedServers", Collections.emptyList()),
                    pmCfg.getBoolean("whitelist", false)
            );
            boolean onlyJoinedServer = pmCfg.getBoolean("onlySendToJoinedServer");
            String fallbackServer = onlyJoinedServer ? pmCfg.getString("joinedServerFallback", null) : null;
            if (fallbackServer != null && fallbackServer.isEmpty()) fallbackServer = null;

            // Everything above can fail on a bad configuration, so the cache comes last.
            MemoryVoteCache newCache = null;
            if ("none".equals(cacheMethod)) {
                getLogger().info("Vote cache none selected for caching: votes that cannot be immediately delivered will be lost.");
            } else if ("memory".equals(cacheMethod)) {
                newCache = new MemoryVoteCache(
                        this,
                        fwdCfg.getTable("memory-cache").getLong("cacheTime", -1L));
                getLogger().info("Using in-memory cache for votes that are not able to be delivered.");
            } else if ("file".equals(cacheMethod)) {
                try {
                    newCache = new FileVoteCache(
                            this,
                            configDir.resolve(fwdCfg.getTable("file-cache").getString("name")).toFile(),
                            fwdCfg.getTable("file-cache").getLong("cacheTime", -1L),
                            voteCache);
                } catch (IOException e) {
                    getLogger().error("Unload to load file cache. Votes will be lost!", e);
                }
            }
            if (newCache != null) {
                newCache = newCache.takeOver(voteCache);
                voteCache = newCache;
            }

            try {
                if (!onlyJoinedServer) {
                    forwardingMethod = new PluginMessagingForwardingSource(channel, filter, this, newCache, dumpRate);
                    getLogger().info("Forwarding votes over PluginMessaging channel '" + channel + "' for vote forwarding!");
                } else {
                    forwardingMethod = new OnlineForwardPluginMessagingForwardingSource(channel, filter, this, newCache, fallbackServer, dumpRate);
                    getLogger().info("Forwarding votes over PluginMessaging channel '" + channel + "' for vote forwarding for online players!");
                }
            } catch (RuntimeException e) {
                getLogger().error("NuVotifier could not set up PluginMessaging for vote forwarding!", e);
                stopUnusedCache(newCache);
                return false;
            }
        } else if ("proxy".equals(fwdMethod)) {
            Toml serverSection = fwdCfg.getTable("proxy");
            List<ProxyForwardingVoteSource.BackendServer> serverList = new ArrayList<>();
            for (String s : serverSection.toMap().keySet()) {
                Toml section = serverSection.getTable(s);
                InetAddress address;
                try {
                    address = InetAddress.getByName(section.getString("address"));
                } catch (UnknownHostException e) {
                    getLogger().info("Address " + section.getString("address") + " couldn't be looked up. Ignoring!");
                    continue;
                }

                Key token = null;
                try {
                    token = KeyCreator.createKeyFrom(section.getString("token", section.getString("key")));
                } catch (IllegalArgumentException e) {
                    getLogger().error(
                            "An exception occurred while attempting to add proxy target '" + s + "' - maybe your token is wrong? " +
                                    "Votes will not be forwarded to this server!", e);
                }

                if (token != null) {
                    ProxyForwardingVoteSource.BackendServer server = new ProxyForwardingVoteSource.BackendServer(s,
                            new InetSocketAddress(address, Math.toIntExact(section.getLong("port"))),
                            token);
                    serverList.add(server);
                }
            }

            forwardingMethod = bootstrap.createForwardingSource(serverList, null);
            getLogger().info("Forwarding votes from this NuVotifier instance to another NuVotifier server.");
        } else {
            getLogger().error("No vote forwarding method '" + fwdMethod + "' known. Defaulting to noop implementation.");
        }

        return true;
    }

    /**
     * Blocks the channel before anything else can fail, because the backend servers listen to it regardless.
     */
    private void blockForwardingChannel(Toml config) {
        try {
            Toml forwarding = config.getTable("forwarding");
            if ("pluginmessaging".equalsIgnoreCase(forwarding.getString("method", "none"))) {
                openForwardingChannel(forwarding.getTable("pluginMessaging").getString("channel", "NuVotifier"));
            }
        } catch (RuntimeException e) {
            logger.error("Unable to read the vote forwarding channel from the configuration.", e);
        }
    }

    /**
     * toml4j keeps the quotes around a key that needs them, such as one with dots.
     */
    private static String unquote(String key) {
        return key.length() > 1 && key.startsWith("\"") && key.endsWith("\"") ? key.substring(1, key.length() - 1) : key;
    }

    private void stopUnusedCache(MemoryVoteCache cache) {
        if (cache == null) return;
        try {
            cache.halt();
        } catch (IOException e) {
            getLogger().error("Unable to save cached votes.", e);
        }
    }

    synchronized void halt() {
        if (bootstrap != null) {
            bootstrap.shutdown();
            bootstrap = null;
        }

        forwardingMethod = null;
        voteSource.close();
    }

    public synchronized boolean reload() {
        try {
            halt();
        } catch (Exception ex) {
            getLogger().error("On halt, an exception was thrown. This may be fine!", ex);
        }

        if (loadOrHalt()) {
            getLogger().info("Reload was successful.");
            return true;
        } else {
            getLogger().error("On reload, there was a problem with the configuration. Votifier currently does nothing!");
            return false;
        }
    }

    /**
     * Leaves nothing running if loading fails, because an open port would accept votes that go nowhere.
     */
    private synchronized boolean loadOrHalt() {
        try {
            if (loadAndBind()) return true;
        } catch (Exception ex) {
            getLogger().error("There was a problem loading the configuration.", ex);
        }

        try {
            halt();
        } catch (Exception ex) {
            getLogger().error("There was a problem loading, and we could not halt the server. Votifier is in an unstable state!", ex);
        }
        return false;
    }

    @Subscribe
    public void onServerStart(ProxyInitializeEvent event) {
        this.scheduler = new VelocityScheduler(server, this);
        this.loggingAdapter = new SLF4JLogger(logger);

        this.getServer().getCommandManager().register("pnvreload", new NVReloadCmd(this));
        this.getServer().getCommandManager().register("ptestvote", new TestVoteCmd(this));

        if (!loadOrHalt())
            gracefulExit();
    }

    @Subscribe
    public void onServerStop(ProxyShutdownEvent event) {
        this.halt();
        logger.info("Votifier disabled.");
    }

    @Subscribe
    public void onProxyReload(ProxyReloadEvent event) {
        this.reload();
    }

    /**
     * Keeps players from sending their own votes to the backend servers over a forwarding channel.
     */
    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (forwardingChannels.contains(event.getIdentifier())) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
        }
    }

    void openForwardingChannel(String channel) {
        ChannelIdentifier id = VelocityUtil.getId(channel);
        // Velocity only fires events for registered channels, so it stays registered as well.
        forwardingChannels.add(id);
        server.getChannelRegistrar().register(id);
    }

    public ProxyServer getServer() {
        return server;
    }

    private Toml loadConfig() throws IOException {
        if (!Files.exists(configDir)) {
            Files.createDirectory(configDir);
        }
        Path configPath = configDir.resolve("config.toml");
        try (Reader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
            return new Toml().read(reader);
        } catch (NoSuchFileException e) {
            // This is ok. Just copy the default and load that.
            // First time run - do some initialization.
            getLogger().info("Configuring Votifier for the first time...");

            // Initialize the configuration file.

            String cfgStr = new String(IOUtil.readAllBytes(VotifierPlugin.class.getResourceAsStream("/config.toml")), StandardCharsets.UTF_8);
            String token = TokenUtil.newToken();
            cfgStr = cfgStr.replace("%ip%", server.getBoundAddress().getAddress().getHostAddress());
            cfgStr = cfgStr.replace("%default_token%", token);

            /*
             * Remind hosted server admins to be sure they have the right
             * port number.
             */
            getLogger().info("------------------------------------------------------------------------------");
            getLogger().info("Assigning NuVotifier to listen on port 8192. If you are hosting BungeeCord on a");
            getLogger().info("shared server please check with your hosting provider to verify that this port");
            getLogger().info("is available for your use. Chances are that your hosting provider will assign");
            getLogger().info("a different port, which you need to specify in config.toml.");
            getLogger().info("------------------------------------------------------------------------------");
            getLogger().info("Assigning NuVotifier to listen to interface 0.0.0.0. This is usually alright,");
            getLogger().info("however, if you want NuVotifier to only listen to one interface for security ");
            getLogger().info("reasons (or you use a shared host), you may change this in the config.toml.");
            getLogger().info("------------------------------------------------------------------------------");
            getLogger().info("Your default Votifier token is in config.toml, under \"tokens\".");
            getLogger().info("You will need to provide this token when you submit your server to a voting");
            getLogger().info("list.");
            getLogger().info("------------------------------------------------------------------------------");

            Files.copy(new ByteArrayInputStream(cfgStr.getBytes(StandardCharsets.UTF_8)), configPath, StandardCopyOption.REPLACE_EXISTING);
            return new Toml().read(cfgStr);
        } catch (IOException | RuntimeException e) {
            // Without the cause, which would be logged as well.
            throw new RuntimeException(ConfigErrors.describe("config.toml", e));
        }
    }

    public Logger getLogger() {
        return logger;
    }

    /**
     * The current Votifier version.
     */
    private String version;

    /**
     * The server bootstrap.
     */
    private VotifierServerBootstrap bootstrap;

    /**
     * The RSA key pair.
     */
    private KeyPair keyPair;

    /**
     * Debug mode flag
     */
    private boolean debug;

    /**
     * Keys used for websites. Replaced as a whole on every load, so removed tokens stop working.
     */
    private volatile Map<String, Key> tokens = Collections.emptyMap();

    /**
     * Method used to forward votes to downstream servers
     */
    private ForwardingVoteSource forwardingMethod;
    private final ReloadableVoteSource voteSource = new ReloadableVoteSource();

    /**
     * The cache of the current or last forwarding source. Its votes move to the next cache on reload.
     */
    private MemoryVoteCache voteCache;

    /**
     * Channels that carry votes to the backend servers. A channel stays in here once it has been used, because the
     * backend servers keep listening to it while forwarding is reloaded or broken.
     */
    private final Set<ChannelIdentifier> forwardingChannels = ConcurrentHashMap.newKeySet();

    private void gracefulExit() {
        logger.error("Votifier did not initialize properly!");
    }

    @Override
    public LoggingAdapter getPluginLogger() {
        return loggingAdapter;
    }

    @Override
    public VotifierScheduler getScheduler() {
        return scheduler;
    }

    public boolean isDebug() {
        return debug;
    }

    @Override
    public Map<String, Key> getTokens() {
        return tokens;
    }

    @Override
    public KeyPair getProtocolV1Key() {
        return keyPair;
    }

    @Override
    public void onVoteReceived(final Vote vote, VotifierSession.ProtocolVersion protocolVersion, String remoteAddress) {
        if (debug) {
            if (protocolVersion == VotifierSession.ProtocolVersion.ONE) {
                logger.info("Got a protocol v1 vote record from " + remoteAddress + " -> " + vote);
            } else {
                logger.info("Got a protocol v2 vote record from " + remoteAddress + " -> " + vote);
            }
        }

        server.getEventManager().fire(new VotifierEvent(vote)).thenAccept(v -> {
            if (v.getResult().isAllowed()) {
                voteSource.forward(v.getVote());
            }
        });
    }

    @Override
    public void onError(Throwable throwable, boolean alreadyHandledVote, String remoteAddress) {
        if (debug) {
            if (alreadyHandledVote) {
                logger.warn("Vote processed, however an exception " +
                        "occurred with a vote from " + remoteAddress, throwable);
            } else {
                logger.warn("Unable to process vote from " + remoteAddress, throwable);
            }
        } else if (!alreadyHandledVote) {
            logger.warn("Unable to process vote from " + remoteAddress);
        }
    }

    @Override
    public Collection<BackendServer> getAllBackendServers() {
        return server.getAllServers().stream().map(s -> new VelocityBackendServer(server, s)).collect(Collectors.toList());
    }

    @Override
    public Optional<BackendServer> getServer(String name) {
        return server.getServer(name).map(s -> new VelocityBackendServer(server, s));
    }
}