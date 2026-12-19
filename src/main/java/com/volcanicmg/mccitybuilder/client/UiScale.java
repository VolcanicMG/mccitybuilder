package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.platform.Window;
import com.volcanicmg.mccitybuilder.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * City Builder's screens' own GUI scale ({@link Config#PLANNER_GUI_SCALE}, 0 = the game's): the window runs at it
 * while one of them is open (mouse, tooltips and screen edges follow), and gets the game's back when it closes.
 */
final class UiScale {
    private UiScale() {}

    /** @return the game's own GUI scale for this window */
    static int game() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getWindow().calculateScale(mc.options.guiScale().get(), mc.isEnforceUnicode());
    }

    /** @return the scale City Builder's screens use: the chosen one, never above the game's */
    static int current() {
        int s = Config.PLANNER_GUI_SCALE.get(), g = game();
        return s <= 0 ? g : Math.min(s, g);
    }

    /** Puts the window at our scale and sizes the screen to it: call first in {@code init()} (opening and every resize go through it). */
    static void apply(Screen s) {
        Window w = Minecraft.getInstance().getWindow();
        w.setGuiScale(current());
        s.width = w.getGuiScaledWidth();
        s.height = w.getGuiScaledHeight();
    }

    /** The game's own scale back: call in {@code removed()} (a screen of ours that opens next sets ours again in its init). */
    static void restore() {
        Minecraft.getInstance().getWindow().setGuiScale(game());
    }

    /** One step smaller; from 1, back to the game's. The open screen is laid out again at once. */
    static void step(Screen s) {
        int c = current();
        Config.PLANNER_GUI_SCALE.set(c > 1 ? c - 1 : 0);
        Config.PLANNER_GUI_SCALE.save();
        Minecraft mc = Minecraft.getInstance();
        s.resize(mc, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }
}
