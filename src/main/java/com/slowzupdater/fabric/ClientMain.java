package com.slowzupdater.fabric;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/** Main menu button, background check while playing, and the hand-over to the helper when the game closes. */
public final class ClientMain implements ClientModInitializer {
    private static boolean toasted;

    @Override
    public void onInitializeClient() {
        Game.init();
        SyncScreen.register();
        if (Game.cfg.checkInGame && Game.check == null) Game.check(false);
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (screen instanceof TitleScreen) Screens.getButtons(screen).add(new MenuButton(screen));
        });
        Runtime.getRuntime().addShutdownHook(new Thread(Game::onExit, "slowzupdater-exit"));
    }

    static int count() {
        var r = Game.last;
        return r == null ? 0 : r.items.size();
    }

    static Component label() {
        var f = Game.check;
        if (f != null && !f.isDone()) return Component.translatable("slowzupdater.menu.checking").withStyle(ChatFormatting.GRAY);
        int n = count(), q = Game.pendingExit.size();
        if (q > 0) return Component.translatable("slowzupdater.menu.queued", q).withStyle(ChatFormatting.AQUA);
        if (n > 0) return Component.translatable("slowzupdater.menu.count", n).withStyle(ChatFormatting.YELLOW);
        return Component.translatable("slowzupdater.menu.ok");
    }

    static final class MenuButton extends Button {
        MenuButton(Screen parent) {
            super(4, 4, 130, 20, label(), b -> Minecraft.getInstance().setScreen(new UpdaterScreen(parent)), DEFAULT_NARRATION);
            setTooltip(Tooltip.create(Component.translatable("slowzupdater.menu.tip")));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            setMessage(label());
            super.renderWidget(g, mx, my, pt);
            if (!toasted && Game.last != null && count() > 0) {
                toasted = true;
                SystemToast.add(Minecraft.getInstance().getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                        Component.literal("SlowzUpdater"), Component.translatable("slowzupdater.toast", count()));
            }
        }
    }
}
