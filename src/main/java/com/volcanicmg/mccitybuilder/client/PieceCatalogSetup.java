package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * A pack's piece set-up and the player's overrides: which folders / blueprints the tools place, the piece groups per family and role, the saved and draft alignments.
 */
final class PieceCatalogSetup {
    private PieceCatalogSetup() {
    }

    /** @return true when a folder (or a blueprint the set-up named in it) holds road / wall pieces */
    static boolean pieceFolder(String f, Map<String, String> setup) {
        if (PieceSets.toolOf(f + "/x.blueprint", setup) != null) return true;
        for (var en : setup.entrySet())
            if (en.getKey().startsWith(PieceSets.TOOL + f + "/") && !en.getKey().substring(PieceSets.TOOL.length() + f.length() + 1).contains("/")
                    && !PieceSets.NONE.equals(en.getValue())) return true;
        return false;
    }

    // Per pack: {families, set-up, the paths the tools place} (worked out again when either changes).
    static final Map<String, Object[]> toolPieces = new HashMap<>();

    /**
     * @return true for a blueprint of a road / wall folder that the road / wall tools don't place (a slope, an unused
     * or excluded piece, a family without a straight): the palette's Other tab; false while the pack's pieces load
     */
    static boolean other(String pack, String path) {
        if (toolOf(pack, path) == null) return false;
        Map<String, PieceSets.Family> fs = families(pack);
        if (fs == null) return false;
        Map<String, String> su = setup(pack);
        Object[] c = toolPieces.get(pack);
        if (c == null || c[0] != fs || c[1] != su) {
            c = new Object[]{fs, su, PieceSets.toolPieces(fs, (f, r) -> groups(pack, f, r))};
            toolPieces.put(pack, c);
        }
        return !((java.util.Set<?>) c[2]).contains(path);
    }

    /** @return a blueprint's tool ("road", "wall" or null) with the pack's set-up applied (built-in, then the player's) */
    static String toolOf(String pack, String path) {
        return PieceSets.toolOf(path, setup(pack));
    }

    // Per pack: the merged set-up (read per decoration and per joint each frame); dropped whenever the overrides change.
    static final Map<String, Map<String, String>> setups = new HashMap<>();

    /** @return the pack's set-up and role keys (read-only): the mod's built-in file overlaid by the player's own */
    static Map<String, String> setup(String pack) {
        return setups.computeIfAbsent(pack, k -> {
            Map<String, String> m = new LinkedHashMap<>(PieceSets.builtIn(pack));
            m.putAll(overrides(pack));
            return java.util.Collections.unmodifiableMap(m);
        });
    }

    /**
     * Applies set-up changes (key to value; null removes the player's key) to the pack's overrides, saves them and
     * sorts the pack's pieces again.
     */
    static void setSetup(String pack, Map<String, String> changes) {
        Map<String, String> m = overrides(pack);
        changes.forEach((k, v) -> {
            if (v == null) m.remove(k);
            else m.put(k, v);
        });
        saveOverrides(pack);
        families.remove(pack);
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }

    /** @return whether the line's family has a piece for any of the roles (true while the family loads: nothing is known to be missing) */
    static boolean hasPiece(Plan.Line l, List<PieceSets.Role> roles) {
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return true;
        for (PieceSets.Role r : roles) if (!groups(l.pack(), f, r).isEmpty()) return true;
        return false;
    }

    /** @return the groups used for a role: the user's override if any (else the built-in one), else every group the classifier found */
    static List<PieceSets.Group> groups(String pack, PieceSets.Family f, PieceSets.Role r) {
        return groups(pack, f, r, setup(pack).get(f.tool() + ":" + f.key() + "|" + r.name()));
    }

    /** @return the groups a role would use were its set-up value {@code o} (null = none set, "-" = none, else a group's base name) */
    static List<PieceSets.Group> groups(String pack, PieceSets.Family f, PieceSets.Role r, String o) {
        List<PieceSets.Group> all = new ArrayList<>(r == PieceSets.Role.STRAIGHT ? f.straights() : f.of(r));
        if (o == null) return all;
        if (o.equals("-")) return List.of();
        for (PieceSets.Family any : families(pack).values())
            if (any.tool().equals(f.tool()) && any.key().equals(f.key()))
                for (List<PieceSets.Group> gs : any.roles().values())
                    for (PieceSets.Group g : gs) if (g.base().equals(o)) return List.of(new PieceSets.Group(g.base(), r, g.pieces(), g.levels()));
        return all;
    }

    /** @return every group of the family (for the editor's choices) */
    static List<PieceSets.Group> allGroups(PieceSets.Family f) {
        List<PieceSets.Group> out = new ArrayList<>();
        for (List<PieceSets.Group> gs : f.roles().values()) out.addAll(gs);
        out.sort(java.util.Comparator.comparing(PieceSets.Group::base));
        return out;
    }

    // ---- overrides (the piece-set editor) ----

    private static Path overridesFile(String pack) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(CityBuilder.MODID).resolve("piecesets").resolve(PieceSets.fileName(pack) + ".txt");
    }

    static Map<String, String> overrides(String pack) {
        return overrides.computeIfAbsent(pack, k -> {
            Map<String, String> m = new LinkedHashMap<>();
            try {
                Path f = overridesFile(pack);
                // A file saved under the old (unhashed) name is still read until the next save writes the new one.
                Path old = f.resolveSibling(PieceSets.legacyFileName(pack) + ".txt");
                // (only when no other installed pack sanitises to that name, so a second non-Latin pack never adopts the first's file)
                if (!Files.exists(f) && Files.exists(old) && !old.equals(f)
                        && Blueprints.packs().stream().filter(o -> PieceSets.legacyFileName(o).equals(PieceSets.legacyFileName(pack))).count() <= 1) f = old;
                if (Files.exists(f)) m.putAll(PieceSets.loadOverrides(Files.readString(f)));
            } catch (Exception e) {
                CityBuilder.LOGGER.warn("City Builder: can't read piece set overrides for {}", pack, e);
            }
            return m;
        });
    }

    /** Sets (or with null, clears) the group used for a role in a family, and saves the pack's overrides. */
    static void override(String pack, String familyKey, PieceSets.Role role, String base) {
        Map<String, String> m = overrides(pack);
        if (base == null) m.remove(familyKey + "|" + role.name());
        else m.put(familyKey + "|" + role.name(), base);
        saveOverrides(pack);
    }

    /** Bumped whenever a pack's overrides change (what is derived from the set-up is worked out again). */
    static int setupVersion;

    private static void saveOverrides(String pack) {
        setups.remove(pack);
        setupVersion++;
        try {
            Path f = overridesFile(pack);
            Files.createDirectories(f.getParent());
            Files.writeString(f, PieceSets.writeOverrides(overrides(pack)));
        } catch (Exception e) {
            CityBuilder.LOGGER.warn("City Builder: can't save piece set overrides for {}", pack, e);
        }
    }

    /**
     * Sets (or with null, resets to auto) a player alignment, saves it with the pack's overrides, and lays the plan out
     * again so it shows at once.
     *
     * @param shiftDepth {shift, depth} or {shift, depth, dy, flags} ({@link PieceLayoutAlign#parseAlign}), or null
     */
    static void setAlignment(String pack, String key, int[] shiftDepth) {
        Map<String, String> m = overrides(pack);
        Map<String, String> dr = drafts.get(pack);
        if (dr != null) dr.remove(key);
        if (shiftDepth == null) m.remove(key);
        else m.put(key, value(shiftDepth));
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }

    /** Sets (or with null, removes) one raw override (a joint setting) and saves the pack's overrides. */
    static void setOverride(String pack, String key, String value) {
        Map<String, String> m = overrides(pack);
        if (value == null) m.remove(key);
        else m.put(key, value);
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }

    /** Drops saved alignments / joint settings and their drafts, saving the overrides once. */
    static void clearAlignments(String pack, java.util.Collection<String> keys) {
        overrides(pack).keySet().removeAll(keys);
        Map<String, String> dr = drafts.get(pack);
        if (dr != null) dr.keySet().removeAll(keys);
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }

    /** @return an alignment's stored value; plain "shift,depth" without dy or overlap, so older versions still read it */
    static String value(int[] a) {
        return PieceLayoutAlign.alignValue(a[0], a[1], PieceLayoutAlign.dy(a), PieceLayoutAlign.overlap(a));
    }

    // Unsaved alignments while the editor adjusts them (pack -> key -> "shift,depth[,dy][,o]"): read before the saved ones,
    // never written to the file.
    static final Map<String, Map<String, String>> drafts = new HashMap<>();

    /** A live (unsaved) alignment while the editor adjusts it; null = no draft (the saved one or auto shows). */
    static void draftAlignment(String pack, String key, int[] shiftDepth) {
        Map<String, String> m = drafts.computeIfAbsent(pack, k -> new HashMap<>());
        if (shiftDepth == null) m.remove(key);
        else m.put(key, value(shiftDepth));
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }

    /** Drops every unsaved alignment (the editor closed, the planner ended) and lays the plan out again. */
    static void clearDrafts() {
        if (drafts.isEmpty()) return;
        drafts.clear();
        PieceLayoutJoints.clearCache();
        PlanLines.linesChanged();
    }
}
