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

    /** @return the scale City Builder's screens use: their own setting (larger or smaller than the game's, as far as the window allows), else the game's */
    static int current() {
        int s = Config.PLANNER_GUI_SCALE.get();
        Minecraft mc = Minecraft.getInstance();
        return s <= 0 ? game() : mc.getWindow().calculateScale(s, mc.isEnforceUnicode());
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
}
