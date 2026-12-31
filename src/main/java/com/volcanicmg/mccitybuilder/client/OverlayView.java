package com.volcanicmg.mccitybuilder.client;

import com.minecolonies.api.colony.ICitizenDataView;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.minecolonies.api.colony.workorders.IWorkOrderView;
import com.minecolonies.core.colony.buildings.moduleviews.BuildingResourcesModuleView;
import com.minecolonies.core.colony.buildings.moduleviews.WorkerBuildingModuleView;
import com.minecolonies.core.colony.buildings.utils.BuildingBuilderResource;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.Overlays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The planner's one combined overlay: huts by staffing, citizens as job-coloured markers, and builders as hammer
 * badges with their site outlined, a faint line from the hut and what they wait for. Data
 * comes from the client colony view (citizen views, work order views, the builder's resources module view, worker
 * module views) and is refreshed four times a second; citizens and builder badges are drawn at their live entities,
 * or faded at the server's last known spot when this client hasn't got the entity (out of range).
 */
final class OverlayView {
    /** A builder at work: its hut, its site box, what it misses, and the builder citizen (may be null). */
    record Site(IBuildingView builder, BlockPos site, AABB box, List<Overlays.Need> needs, ICitizenDataView citizen) {
    }

    /**
     * A citizen marker in the world: position, colour, the citizen, its builder site for builders, its workplace's hut
     * item for workers (null: none), what its entity holds in the main hand (empty: nothing) and wears: the best
     * armour piece (chest > head > legs > feet; empty: none) and how many of the four slots are filled. {@code far}:
     * no loaded entity, drawn at the last known spot (or the workplace).
     */
    record Marker(Vec3 pos, int color, ICitizenDataView citizen, Site site, net.minecraft.world.item.ItemStack icon, net.minecraft.world.item.ItemStack held,
                  net.minecraft.world.item.ItemStack armour, int armourPieces, boolean far) {
        /** @return the main icon: the held item, else the workplace hut item (a builder: the item it needs next), else null */
        net.minecraft.world.item.ItemStack mainIcon() {
            return !held.isEmpty() ? held : icon;
        }
    }

    static List<Site> sites = List.of();
    static List<Marker> markers = List.of();
    static Map<BlockPos, Overlays.Staff> staff = Map.of();
    /** Hut staffing: {assigned, slots} per hut with job slots. */
    static Map<BlockPos, int[]> counts = Map.of();
    private static long lastRefresh;

    private OverlayView() {
    }

    /**
     * Rebuilds the combined overlay at most four times a second: builders (site, hammer badge, waiting materials),
     * then every other citizen as a job-coloured marker, and the huts' staffing. Builders are listed last so their
     * badges draw above the citizen dots.
     */
    static void refresh(IColonyView colony) {
        if (colony == null || System.currentTimeMillis() - lastRefresh < 250) return;
        lastRefresh = System.currentTimeMillis();
        List<Site> s = new ArrayList<>();
        List<Marker> builders = new ArrayList<>(), citizens = new ArrayList<>();
        Map<BlockPos, Overlays.Staff> st = new HashMap<>();
        Map<BlockPos, int[]> ct = new HashMap<>();
        java.util.Set<Integer> builderIds = new java.util.HashSet<>();
        live = liveCitizens(colony.getID());
        for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values()) {
            if (b instanceof BuildingBuilder.View) {
                ICitizenDataView who = null;
                for (int id : b.getAllAssignedCitizens()) {
                    who = colony.getCitizen(id);
                    builderIds.add(id);
                }
                IWorkOrderView order = null;
                for (IWorkOrderView o : colony.getWorkOrders()) if (o.isClaimed() && b.getID().equals(o.getClaimedBy())) order = o;
                List<Overlays.Need> needs = new ArrayList<>();
                net.minecraft.world.item.ItemStack next = null;
                boolean nextLacks = false;
                BuildingResourcesModuleView res = b.getModuleViewByType(BuildingResourcesModuleView.class);
                if (res != null)
                    for (BuildingBuilderResource r : res.getResources().values()) {
                        var a = r.getAvailabilityStatus();
                        // The marker shows the first thing it lacks outright, else one it needs more of (deliveries are on their way).
                        if (order != null && (a == BuildingBuilderResource.RessourceAvailability.DONT_HAVE
                                || a == BuildingBuilderResource.RessourceAvailability.NEED_MORE && next == null)) {
                            boolean lacks = a == BuildingBuilderResource.RessourceAvailability.DONT_HAVE;
                            if (next == null || lacks && !nextLacks) {
                                next = r.getItemStack();
                                nextLacks = lacks;
                            }
                        }
                        if (a == BuildingBuilderResource.RessourceAvailability.DONT_HAVE || a == BuildingBuilderResource.RessourceAvailability.NEED_MORE
                                || a == BuildingBuilderResource.RessourceAvailability.IN_DELIVERY)
                            needs.add(new Overlays.Need(r.getName(), r.getAmount() - r.getAvailable()));
                    }
                Site site = new Site(b, order == null ? null : order.getLocation(), order == null ? null : order.getBoundingBox(), Overlays.waiting(needs, 8), who);
                s.add(site);
                Vec3 at = where(who);
                if (at != null) builders.add(marker(at, 0xFFFFD040, who, site, next));
            }
            int slots = 0, assigned = 0;
            for (WorkerBuildingModuleView w : b.getModuleViews(WorkerBuildingModuleView.class)) {
                slots += w.getMaxInhabitants();
                assigned += w.getAssignedCitizens().size();
            }
            st.put(b.getID(), Overlays.staffing(assigned, slots));
            if (slots > 0) ct.put(b.getID(), new int[]{assigned, slots});
        }
        if (com.volcanicmg.mccitybuilder.Config.SHOW_CITIZENS.get())
            for (ICitizenDataView c : colony.getCitizens().values()) {
                if (builderIds.contains(c.getId())) continue;
                Vec3 at = where(c);
                if (at != null) citizens.add(marker(at, Overlays.jobColor(c.getJob()), c, null, hutItem(colony, c)));
            }
        citizens.addAll(builders);
        // The underground view: nothing over what is cut away.
        if (Cutaway.on()) {
            s.removeIf(x -> x.site() != null && Cutaway.above(x.box() != null && x.box().getSize() > 0 ? x.box().minY : x.site().getY()));
            citizens.removeIf(m -> Cutaway.above(m.pos().y - 2.5));
            st.keySet().removeIf(OverlayView::cutAway);
            ct.keySet().removeIf(OverlayView::cutAway);
        }
        sites = s;
        markers = citizens;
        staff = st;
        counts = ct;
    }

    private static boolean cutAway(BlockPos hut) {
        IBuildingView b = Planner.colony() == null ? null : Planner.colony().getClientBuildingManager().getBuilding(hut);
        return b != null && Cutaway.above(Planner.box(b)[1]);
    }

    private static final net.minecraft.world.entity.EquipmentSlot[] ARMOUR = {net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.HEAD,
            net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};

    /** A marker with the entity's equipment (vanilla syncs held and worn items to the client). */
    private static Marker marker(Vec3 at, int color, ICitizenDataView c, Site site, net.minecraft.world.item.ItemStack icon) {
        Entity e = entity(c);
        net.minecraft.world.item.ItemStack held = net.minecraft.world.item.ItemStack.EMPTY, best = net.minecraft.world.item.ItemStack.EMPTY;
        int pieces = 0;
        if (e instanceof net.minecraft.world.entity.LivingEntity le) {
            held = le.getMainHandItem();
            for (var slot : ARMOUR) {
                net.minecraft.world.item.ItemStack st = le.getItemBySlot(slot);
                if (st.isEmpty()) continue;
                pieces++;
                if (best.isEmpty()) best = st;
            }
        }
        return new Marker(at, color, c, site, icon, held, best, pieces, e == null);
    }

    /** @return the hut block item of the citizen's workplace (its building type's block), or null without a job there */
    private static net.minecraft.world.item.ItemStack hutItem(IColonyView colony, ICitizenDataView c) {
        if (c.getJob() == null || c.getJob().isEmpty() || c.getWorkBuilding() == null) return null;
        IBuildingView b = colony.getClientBuildingManager().getBuilding(c.getWorkBuilding());
        return b == null || b.getBuildingType() == null ? null : new net.minecraft.world.item.ItemStack(b.getBuildingType().getBuildingBlock());
    }

    /**
     * @return where to draw the citizen: its live entity; without one (beyond tracking range, in unloaded chunks) the
     * view's {@code getPosition()}, MineColonies' {@code CitizenData.lastPosition} (sent only with citizen view
     * updates, so it lags: drawn faded), else its workplace; null when neither is known
     */
    private static Vec3 where(ICitizenDataView c) {
        Entity e = entity(c);
        if (e != null) return e.position().add(0, e.getBbHeight() + 0.3, 0);
        // Present but dying / removed: no marker (the last known spot is only for citizens this client hasn't got).
        if (c == null || present(c) != null) return null;
        BlockPos p = c.getPosition();
        if (p == null || p.equals(BlockPos.ZERO)) p = c.getWorkBuilding();
        if (p == null || p.equals(BlockPos.ZERO)) return null;
        return Vec3.atBottomCenterOf(p).add(0, 2.1, 0);
    }

    // The colony's citizen entities this client has (by civilian id), found at the last refresh.
    private static Map<Integer, Entity> live = Map.of();

    /** @return the colony's loaded citizen entities by civilian id (visitors are guests, not citizens: left out) */
    private static Map<Integer, Entity> liveCitizens(int colony) {
        Minecraft mc = Minecraft.getInstance();
        Map<Integer, Entity> out = new HashMap<>();
        if (mc.level == null) return out;
        for (Entity e : mc.level.entitiesForRendering())
            if (e instanceof com.minecolonies.api.entity.citizen.AbstractEntityCitizen ce && !(e instanceof com.minecolonies.core.entity.visitor.VisitorCitizen)
                    && ce.getCivilianID() > 0 && ce.getCitizenColonyHandler().getColonyId() == colony) out.put(ce.getCivilianID(), e);
        return out;
    }

    /**
     * @return the citizen's live entity, or null when this client hasn't got it (out of the player's entity tracking
     * range, or not spawned). Found by civilian id: the view's entity id goes stale when the entity is reloaded or
     * respawned (a new id, sent only with the next citizen view update), which left those citizens without a dot.
     */
    private static Entity entity(ICitizenDataView c) {
        Entity e = present(c);
        return e != null && Overlays.showCitizen(true, e.isAlive() && !e.isRemoved()) ? e : null;
    }

    /** @return the citizen's entity on this client, alive or not, or null when the client hasn't got one */
    private static Entity present(ICitizenDataView c) {
        if (c == null) return null;
        Entity e = live.get(c.getId());
        if (e == null) {
            Minecraft mc = Minecraft.getInstance();
            Entity byId = mc.level == null ? null : mc.level.getEntity(c.getEntityId());
            // The view's entity id can outlive the citizen and be reused: only a citizen entity that is this citizen counts.
            if (byId instanceof com.minecolonies.api.entity.citizen.AbstractEntityCitizen ce && (ce.getCivilianID() == 0 || ce.getCivilianID() == c.getId())) e = byId;
        }
        return e;
    }

    /** @return about how far from the player (blocks) this client is sent citizens: beyond it they have no dot */
    static int citizenRange() {
        return com.minecolonies.api.entity.ModEntities.CITIZEN.clientTrackingRange() * 16;
    }

    /** World part: builder sites (cyan box, a faint line from the hut) and under-staffed huts (red / amber boxes). */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        for (Site s : sites) {
            if (s.site() == null) continue;
            AABB box = s.box() != null && s.box().getSize() > 0 ? s.box() : new AABB(s.site());
            LevelRenderer.renderLineBox(pose, lines, box.inflate(0.05), 0.3f, 0.85f, 1f, 0.8f);
            Vec3 a = Vec3.atCenterOf(s.builder().getPosition()).add(0, 1, 0), b = Vec3.atCenterOf(s.site()).add(0, 1, 0);
            var m = pose.last();
            Vec3 n = b.subtract(a).normalize();
            lines.addVertex(m, (float) a.x, (float) a.y, (float) a.z).setColor(0.3f, 0.85f, 1f, 0.35f).setNormal(m, (float) n.x, (float) n.y, (float) n.z);
            lines.addVertex(m, (float) b.x, (float) b.y, (float) b.z).setColor(0.3f, 0.85f, 1f, 0.35f).setNormal(m, (float) n.x, (float) n.y, (float) n.z);
        }
        if (!com.volcanicmg.mccitybuilder.Config.SHOW_STAFFING.get()) return;
        for (var en : staff.entrySet()) {
            IBuildingView b = Planner.colony() == null ? null : Planner.colony().getClientBuildingManager().getBuilding(en.getKey());
            if (b == null || en.getValue() == Overlays.Staff.FULL || en.getValue() == Overlays.Staff.NO_JOBS) continue;
            boolean none = en.getValue() == Overlays.Staff.NONE;
            LevelRenderer.renderLineBox(pose, lines, Planner.aabb(b).inflate(0.05), 1f, none ? 0.25f : 0.7f, none ? 0.25f : 0.15f, 1f);
        }
    }
}
