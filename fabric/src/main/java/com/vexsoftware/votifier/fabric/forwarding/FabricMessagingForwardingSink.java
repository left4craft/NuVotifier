package com.vexsoftware.votifier.fabric.forwarding;

import com.vexsoftware.votifier.fabric.NuVotifier;
import com.vexsoftware.votifier.support.forwarding.AbstractPluginMessagingForwardingSink;
import com.vexsoftware.votifier.support.forwarding.ForwardedVoteListener;
import com.vexsoftware.votifier.util.LogEscaper;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class FabricMessagingForwardingSink extends AbstractPluginMessagingForwardingSink {

    // Payload types can only be registered once per identifier, but this sink is
    // recreated whenever the mod is reloaded - so keep and reuse registered types.
    private static final Map<Identifier, CustomPacketPayload.Type<VotePayload>> REGISTERED_TYPES = new ConcurrentHashMap<>();

    private final Identifier channelId;

    public FabricMessagingForwardingSink(String channel, ForwardedVoteListener listener) {
        super(listener);
        this.channelId = Identifier.parse(channel);
        CustomPacketPayload.Type<VotePayload> payloadType = REGISTERED_TYPES.computeIfAbsent(channelId, id -> {
            CustomPacketPayload.Type<VotePayload> type = new CustomPacketPayload.Type<>(id);
            PayloadTypeRegistry.serverboundPlay().register(type, CustomPacketPayload.codec(
                    (payload, buf) -> buf.writeBytes(payload.data),
                    buf -> {
                        byte[] data = new byte[buf.readableBytes()];
                        buf.readBytes(data);
                        return new VotePayload(type, data);
                    }));
            return type;
        });
        ServerPlayNetworking.registerGlobalReceiver(payloadType, this::receive);
    }

    @Override
    public void halt() {
        ServerPlayNetworking.unregisterGlobalReceiver(channelId);
    }

    private void receive(VotePayload payload, ServerPlayNetworking.Context context) {
        try {
            this.handlePluginMessage(payload.data);
        } catch (Exception e) {
            NuVotifier.LOGGER.error("There was an unknown error when processing a forwarded vote.", LogEscaper.escape(e));
        }
    }

    private static final class VotePayload implements CustomPacketPayload {
        private final CustomPacketPayload.Type<VotePayload> type;
        private final byte[] data;

        private VotePayload(CustomPacketPayload.Type<VotePayload> type, byte[] data) {
            this.type = type;
            this.data = data;
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return type;
        }
    }
}
