package com.unknownmod.voice;

import com.unknownmod.state.GhostStateManager;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;

public final class GhostVoicePlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() {
        return "unknownmod";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(EntitySoundPacketEvent.class, GhostVoicePlugin::filter);
        registration.registerEvent(LocationalSoundPacketEvent.class, GhostVoicePlugin::filter);
        registration.registerEvent(StaticSoundPacketEvent.class, GhostVoicePlugin::filter);
    }

    private static void filter(SoundPacketEvent<?> event) {
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        if (sender != null && receiver != null && !GhostStateManager.sameVoiceGroup(
                sender.getPlayer().getUuid(), receiver.getPlayer().getUuid())) {
            event.cancel();
        }
    }
}