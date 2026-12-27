package data.scripts.testlab;

import com.fs.starfarer.api.*;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.listeners.ListenerUtil;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.*;
import com.fs.starfarer.api.impl.campaign.DModManager;
import com.fs.starfarer.api.impl.campaign.FleetEncounterContext;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.mission.FleetSide;
import com.fs.starfarer.campaign.fleet.FleetMemberStatus;
import com.fs.starfarer.combat.CombatEngine;
import com.fs.starfarer.combat.CombatState;
import com.fs.state.AppDriver;
import org.json.*;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.CompositeUnitAPI;
import org.moci.mechlib.api.CompositeCampaignAPI;
import org.moci.mechlib.api.TransformAPI;

import java.io.IOException;
import java.util.*;

/** Runs only in the staged Lab mod. The game handles retreat, losses and both deployments. */
public final class CompositeEngagementCheck extends BaseModPlugin implements InteractionDialogPlugin {
    private final MechLibBridge bridge = new MechLibBridge();
    private static CompositeEngagementCheck active;
    private FleetEncounterContext context;
    private final Map<String, FleetMemberAPI> members = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private final JSONObject samples = new JSONObject();
    private InteractionDialogAPI dialog;
    private String owner;
    private int sequence, rounds;
    private boolean ready, done, saving, saved;
    private static final String VARIANT = "mechlib_flight_frame_Test";
    private static final String FRAME = "mechlib_flight_frame";
    private static final Set<String> DAMAGED = Set.of("separate", "redocked", "disabled");
    private static final List<String> EJECT_ON_LOSS = List.of("emergency", "disabled");
    private static final List<String> KEEP = List.of("independent", "restore", "lostLater", "recoverBoth");
    private String officerId;
    private final Map<String, FleetMemberAPI> retained = new LinkedHashMap<>();
    private final Map<String, Float> beforeCr = new HashMap<>();
    private static final Map<String, Float> SURVIVORS = Map.of(
            "separate", .61f, "coreFirst", .46f, "frameFirst", .32f, "redocked", .73f, "enemy", .52f);

    @Override public void onApplicationLoad() { bridge.onApplicationLoad(); }

    @Override public void onGameLoad(boolean fresh) {
        bridge.onGameLoad(fresh);
        var sector = Global.getSector();
        if (!(sector.getPersistentData().get("moci.lab.owner") instanceof String run)) return;
        if (!fresh && !(saved && run.equals(owner))) return;
        owner = run;
        active = this;
        sector.addTransientScript(new EveryFrameScript() {
            boolean started;
            public boolean isDone() { return started; }
            public boolean runWhilePaused() { return true; }
            public void advance(float amount) {
                if (started || Global.getCurrentState() != GameState.CAMPAIGN || sector.getCampaignUI().isShowingDialog()) return;
                started = true;
                try {
                    sector.setPaused(true);
                    var player = sector.getPlayerFleet();
                    if (!fresh) {
                        verifyReload(player);
                        return;
                    }
                    var enemy = Global.getFactory().createEmptyFleet("pirates", "Test", true);
                    player.getContainingLocation().addEntity(enemy);
                    enemy.setLocation(player.getLocation().x + 50, player.getLocation().y);
                    player.getCargo().addCrew(1500);
                    enemy.getCargo().addCrew(500);
                    for (String name : List.of("separate", "coreFirst", "frameFirst", "lost", "redocked", "emergency", "disabled", "enemy")) {
                        var fleet = name.equals("enemy") ? enemy : player;
                        var member = fleet.getFleetData().addFleetMember(VARIANT);
                        if (DAMAGED.contains(name)) {
                            var variant = member.getVariant().clone();
                            if (!DModManager.setDHull(variant)) throw new IllegalStateException("Expected clean frame");
                            variant.addPermaMod("increased_maintenance");
                            member.setVariant(variant, false, false);
                            member.updateStats();
                        }
                        member.getRepairTracker().setCR(.7f);
                        members.put(name, member);
                    }
                    for (String name : KEEP) {
                        var member = player.getFleetData().addFleetMember(FRAME + "_keep_Test");
                        member.setShipName(name);
                        if (name.equals("restore")) {
                            var variant = member.getVariant().clone();
                            if (!DModManager.setDHull(variant)) throw new IllegalStateException("Expected clean keep frame");
                            variant.addPermaMod("increased_maintenance");
                            member.setVariant(variant, false, false);
                            member.updateStats();
                        }
                        if (name.equals("independent")) {
                            var officer = sector.getFaction("player").createRandomPerson();
                            player.getFleetData().addOfficer(officer);
                            member.setCaptain(officer);
                            officerId = officer.getId();
                        }
                        member.getRepairTracker().setCR(.7f);
                        members.put(name, member);
                    }
                    player.getFleetData().syncIfNeeded();
                    enemy.getFleetData().syncIfNeeded();
                    var battle = Global.getFactory().createBattle(player, enemy);
                    battle.genCombined();
                    battle.takeSnapshots();
                    context = new ObservedEncounter();
                    context.setBattle(battle);
                    if (!sector.getCampaignUI().showInteractionDialog(active, enemy)) throw new IllegalStateException("dialog");
                    publish("campaign");
                } catch (RuntimeException | LinkageError e) { fail(e); }
            }
        });
    }

    private final class ObservedEncounter extends FleetEncounterContext {
        @Override protected void applyResultToFleets(EngagementResultAPI result) {
            // Inspect the inputs before vanilla computes crew losses and resets damage taken.
            for (var entry : SURVIVORS.entrySet()) {
                var status = (FleetMemberStatus) members.get(entry.getKey()).getStatus();
                float expected = rounds == 1 ? 1f - entry.getValue() : switch (entry.getKey()) {
                    case "separate" -> .19f; // .61 to .42
                    case "frameFirst" -> .32f; // killed after the retreat order
                    default -> 0f;
                };
                check(close(status.getStatus(2).getHullDamageTaken(), expected), entry.getKey() + " false hull loss");
                if (rounds == 1 || !entry.getKey().equals("frameFirst")) {
                    float cellLoss = rounds == 1 ? .65f : entry.getKey().equals("separate") ? .2f : 0f;
                    check(close(status.getStatus(2).getArmorDamageTaken(), cellLoss / 120f), entry.getKey() + " armor loss");
                }
            }
            if (rounds == 1) for (String name : EJECT_ON_LOSS) {
                var status = (FleetMemberStatus) members.get(name).getStatus();
                check(close(status.getStatus(2).getHullDamageTaken(), .32f), name + " charged to surviving core");
                check(close(status.getStatus(2).getArmorDamageTaken(), .65f / 120f), name + " changed core armor loss");
            }
            try { sample("beforeLosses"); }
            catch (JSONException e) { throw new IllegalStateException(e); }
            super.applyResultToFleets(result);
        }
    }

    @Override public void init(InteractionDialogAPI dialog) { this.dialog = dialog; ready = true; }
    @Override public void optionSelected(String text, Object data) {}
    @Override public void optionMousedOver(String text, Object data) {}
    @Override public Object getContext() { return context; }
    @Override public Map<String, MemoryAPI> getMemoryMap() { return Map.of(); }

    @Override public void advance(float amount) {
        if (!ready || done) return;
        ready = false;
        var battle = context.getBattle();
        BattleCreationContext creation = new BattleCreationContext(battle.getPlayerCombined(), FleetGoal.ATTACK,
                battle.getNonPlayerCombined(), FleetGoal.ATTACK);
        creation.aiRetreatAllowed = false;
        creation.objectivesAllowed = false;
        rounds++;
        publish("starting-" + rounds);
        dialog.startBattle(creation);
    }

    @Override public void backFromEngagement(EngagementResultAPI result) {
        try {
            result.setBattle(context.getBattle());
            sample("native");
            context.processEngagementResults(result);
            sample("campaign");
            var side = result.didPlayerWin() ? result.getWinnerResult() : result.getLoserResult();
            if (rounds == 2) {
                var both = members.get("separate");
                check(side.getRetreated().contains(both) && !both.getStatus().isDetached(2)
                        && close(both.getStatus().getHullFraction(2), .42f), "both retreated");
                var killed = members.get("frameFirst").getStatus();
                check(killed.isDetached(2) && killed.getHullFraction(2) == 0f, "killed while retreating");
                recoverFrames();
                finishEncounter();
                return;
            }
            for (String name : List.of("frameFirst", "lost")) {
                check(side.getRetreated().contains(members.get(name)), name + " did not retreat");
            }
            check(side.getDestroyed().contains(members.get("emergency")), "missing frame breakup");
            check(side.getDisabled().contains(members.get("disabled")), "missing disabled frame");
            for (var entry : SURVIVORS.entrySet()) {
                var name = entry.getKey();
                var status = (FleetMemberStatus) members.get(name).getStatus();
                check(!status.isDetached(2) && close(status.getHullFraction(2), entry.getValue()), name + " core hull");
                check(close(status.getHullFraction(1), .81f) && !status.isDetached(1), name + " auxiliary module");
            }
            var lost = members.get("lost").getStatus();
            check(lost.isDetached(2) && lost.getHullFraction(2) == 0f, "destroyed core restored");
            for (String name : EJECT_ON_LOSS) {
                var status = members.get(name).getStatus();
                check(!status.isDetached(2) && close(status.getHullFraction(2), .68f)
                        && status.getHullFraction(0) == 0f, name + " core or frame loss");
            }
            inspectSurvivors();
            done = !failures.isEmpty();
            publish("settled");
            ready = !done;
        } catch (Exception | LinkageError e) { fail(e); }
    }

    private void inspectSurvivors() throws JSONException {
        var player = Global.getSector().getPlayerFleet();
        var ships = player.getFleetData().getMembersListCopy();
        for (String name : KEEP) {
            var frame = members.get(name);
            var found = ships.stream().filter(m -> name.equals(m.getShipName()) && "lasher".equals(m.getHullId())).toList();
            check(!ships.contains(frame) && found.size() == 1, name + " independent core count " + found.size());
            if (found.size() != 1) continue;
            var core = found.get(0);
            retained.put(name, core);
            if (name.equals("independent")) check(officerId.equals(core.getCaptain().getId()), "core lost officer");
            float cost = core.getDeployCost(), cr = core.getRepairTracker().getCR();
            samples.put("retained-" + name, new JSONObject().put("id", core.getId()).put("beforeCr", beforeCr.get(name))
                    .put("deploymentCr", cost).put("cr", cr).put("dp", core.getDeploymentPointsCost())
                    .put("hull", core.getStatus().getHullFraction()));
            check(cost > 0 && close(cr, Math.max(0f, beforeCr.get(name) - cost)), name + " deployment CR " + cr);
            check(close(core.getStatus().getHullFraction(), .68f)
                    && "harpoon".equals(core.getVariant().getWeaponId("WS 001")), name + " hull/loadout");
            check(frame.getVariant().getModuleVariant("CORE").getNonBuiltInWeaponSlots().isEmpty(),
                    name + " duplicates weapons on wreck");
            check(context.getBattle().getSourceFleet(core) == player
                    && context.getBattle().getPlayerCombined().getFleetData().getMembersListCopy().contains(core),
                    name + " missing from combined fleet");
        }
    }

    private void recoverFrames() throws JSONException {
        var battle = context.getBattle();
        var player = Global.getSector().getPlayerFleet();
        var recovered = List.of(members.get("disabled"), members.get("restore"), members.get("lostLater"),
                members.get("recoverBoth"), retained.get("recoverBoth"));
        check(!player.getFleetData().getMembersListCopy().contains(retained.get("recoverBoth"))
                && !player.getFleetData().getMembersListCopy().contains(retained.get("lostLater")), "second round lost no cores");
        for (var member : recovered)
            FleetEncounterContext.prepareShipForRecovery(member, true, true, false, 1f, 1f, new Random(73));
        float reset = members.get("disabled").getStatus().getHullFraction(2);
        check(reset >= .1f && reset < .2f, "recovery did not exercise vanilla randomization " + reset);
        FleetEncounterContext.recoverShips(recovered, context, battle.getPlayerCombined(), battle.getNonPlayerCombined());
        ListenerUtil.reportShipsRecovered(recovered, dialog);
        var fleet = player.getFleetData().getMembersListCopy();
        var normal = members.get("disabled");
        var returned = members.get("restore");
        check(fleet.containsAll(recovered.subList(0, 4)) && !normal.getStatus().isDetached(2)
                && close(normal.getStatus().getHullFraction(2), .68f), "default recovery lost core HP");
        check(fleet.contains(retained.get("independent")) && !fleet.contains(retained.get("restore"))
                && !fleet.contains(retained.get("lostLater")), "duplicate or missing independent core");
        check(!returned.getStatus().isDetached(2) && close(returned.getStatus().getHullFraction(2), .47f)
                && "harpoon".equals(returned.getVariant().getModuleVariant("CORE").getWeaponId("WS 001")),
                "latest core was not reinstalled");
        check(members.get("lostLater").getVariant().getModuleVariant("CORE").getNonBuiltInWeaponSlots().isEmpty(),
                "recovered wreck duplicated lost core weapons");
        var both = members.get("recoverBoth");
        check(!fleet.contains(retained.get("recoverBoth")) && !both.getStatus().isDetached(2)
                && close(both.getStatus().getHullFraction(2), retained.get("recoverBoth").getStatus().getHullFraction())
                && "harpoon".equals(both.getVariant().getModuleVariant("CORE").getWeaponId("WS 001")),
                "recovery of both duplicated or stripped the core");
        samples.put("recovered", new JSONObject().put("randomized", reset).put("restored", normal.getStatus().getHullFraction(2))
                .put("returned", returned.getStatus().getHullFraction(2)));
    }

    private void finishEncounter() throws JSONException {
        var sector = Global.getSector();
        var battle = context.getBattle();
        var winner = battle.getPlayerSide() == battle.getSideOne() ? BattleAPI.BattleSide.ONE : BattleAPI.BattleSide.TWO;
        // Freeze repairs only after both engagements. Even one fleet tick changes
        // hull and armor by 1/6000 during the transition to campaign space.
        for (var member : sector.getPlayerFleet().getFleetData().getMembersListCopy())
            member.getRepairTracker().setSuspendRepairs(true);
        context.applyAfterBattleEffectsIfThereWasABattle();
        battle.leave(sector.getPlayerFleet(), true);
        battle.finish(winner, true);
        sector.getPlayerFleet().getFleetData().syncIfNeeded();
        // Isolate vanilla recovery from settlement. Use the discarded frame only, never re-add it.
        var discarded = members.get("emergency");
        if (sector.getPlayerFleet().getFleetData().getMembersListCopy().contains(discarded))
            throw new IllegalStateException("Breakup case unexpectedly returned to the fleet");
        float before = discarded.getStatus().getHullFraction(2);
        FleetEncounterContext.prepareShipForRecovery(discarded, true, true, false, 1f, 1f, new Random(73));
        samples.put("vanillaRecovery", new JSONObject().put("seed", 73).put("before", before)
                .put("after", discarded.getStatus().getHullFraction(2)));
        dialog.dismiss();
        dialog = null;
        context = null;
        sector.setPaused(true);
        sector.addTransientScript(new EveryFrameScript() {
            boolean loading;
            public boolean isDone() { return done || loading; }
            public boolean runWhilePaused() { return true; }
            public void advance(float amount) {
                var ui = sector.getCampaignUI();
                if (ui.isShowingDialog() || ui.isShowingMenu() || loading || done) return;
                if (!saving) {
                    saving = true;
                    try { sample("save"); }
                    catch (JSONException e) { fail(e); return; }
                    publish("saving");
                    ui.cmdSave();
                } else if (saved) {
                    loading = true;
                    publish("loading");
                    ui.quickLoad();
                }
            }
        });
    }

    @Override public void afterGameSave() { if (saving) saved = true; }
    @Override public void onGameSaveFailed() { fail(new IllegalStateException("Campaign save failed")); }

    private void verifyReload(CampaignFleetAPI player) {
        try {
            var fleet = player.getFleetData().getMembersListCopy();
            var independent = fleet.stream().filter(m -> "lasher".equals(m.getHullId())).toList();
            check(independent.size() == 1 && independent.get(0).getId().equals(retained.get("independent").getId())
                    && officerId.equals(independent.get(0).getCaptain().getId())
                    && close(independent.get(0).getStatus().getHullFraction(), .68f), "unexpected independent core after reload");
            for (var row : Map.of("disabled", .68f, "restore", .47f).entrySet()) {
                var restored = fleet.stream().filter(m -> m.getId().equals(members.get(row.getKey()).getId())).findFirst().orElseThrow();
                check(close(restored.getStatus().getHullFraction(2), row.getValue()) && !restored.getStatus().isDetached(2),
                        row.getKey() + " recovered core changed on reload");
            }
            check(fleet.stream().noneMatch(m -> m.getId().equals(members.get("emergency").getId())), "frame restored");
            for (var row : Map.of("separate", .42f, "coreFirst", .46f, "frameFirst", 0f, "lost", 0f, "redocked", .73f).entrySet()) {
                String name = row.getKey();
                var old = members.get(name);
                var restored = fleet.stream().filter(m -> m.getId().equals(old.getId())).findFirst().orElseThrow();
                var status = (FleetMemberStatus) restored.getStatus();
                if (DAMAGED.contains(name)) check(damaged(restored.getVariant()), name + " lost D-mod on reload");
                boolean lost = row.getValue() == 0f;
                float armor = status.getStatus(2).computeAverageArmorFraction();
                // One of the Lasher's 120 cells was damaged to 35%, then to 15% in the repeat case.
                float cellLoss = name.equals("separate") ? .85f : .65f;
                check(restored != old && restored.getRepairTracker().isSuspendRepairs()
                        && status.isDetached(2) == lost && close(status.getHullFraction(2), row.getValue())
                        && close(status.getHullFraction(1), .81f) && close(armor, lost ? 0f : 1f - cellLoss / 120f),
                        name + " after reload");
                samples.put("reload-" + name, new JSONObject().put("member", restored.getId()).put("core", status.getHullFraction(2))
                        .put("detached", status.isDetached(2)).put("armor", armor));
            }
            done = true;
            publish("complete");
        } catch (Exception | LinkageError e) { fail(e); }
    }

    private void sample(String phase) throws JSONException {
        JSONObject rows = new JSONObject();
        for (var entry : members.entrySet()) {
            FleetMemberStatus s = (FleetMemberStatus) entry.getValue().getStatus();
            var spec = entry.getValue().getHullSpec();
            rows.put(entry.getKey(), new JSONObject().put("hullId", spec.getHullId()).put("dParent", spec.getDParentHullId())
                    .put("frame", s.getHullFraction(0)).put("aux", s.getHullFraction(1))
                    .put("core", s.getHullFraction(2)).put("detached", s.isDetached(2))
                    .put("damage", s.getStatus(2).getHullDamageTaken()).put("armorDamage", s.getStatus(2).getArmorDamageTaken())
                    .put("armor", s.getStatus(2).computeAverageArmorFraction()));
        }
        samples.put(phase + rounds, rows);
    }

    private static boolean damaged(ShipVariantAPI variant) {
        var spec = variant.getHullSpec();
        return (FRAME + "_default_D").equals(spec.getHullId()) && FRAME.equals(spec.getDParentHullId())
                && variant.hasHullMod("increased_maintenance") && DModManager.getNumDMods(variant) == 1;
    }

    private void check(boolean ok, String reason) { if (!ok) failures.add(reason); }
    private static boolean close(float a, float b) { return Math.abs(a - b) < .0001f; }
    private void fail(Throwable e) {
        Global.getLogger(getClass()).error("[MECHLIB-ENGAGEMENT] failed", e);
        failures.add(e.toString());
        done = true;
        publish("error");
    }

    private void publish(String phase) {
        try {
            JSONObject data = new JSONObject().put("run", owner).put("phase", phase).put("sequence", ++sequence)
                    .put("rounds", rounds).put("samples", samples).put("failures", new JSONArray(failures))
                    .put("result", !done ? "running" : failures.isEmpty() ? "passed" : "failed");
            Global.getSettings().writeTextFileToCommon("mechlib_engagement_" + (sequence & 1) + ".json", data.toString());
            Global.getLogger(getClass()).info("[MECHLIB-ENGAGEMENT] " + data);
        } catch (IOException | JSONException e) { throw new IllegalStateException(e); }
    }

    public static final class Combat extends BaseEveryFrameCombatPlugin {
        private final Map<String, ShipAPI> frames = new LinkedHashMap<>();
        private final Map<String, ShipAPI> cores = new LinkedHashMap<>();
        private CombatEngine engine;
        private float time;
        private int step;

        @Override public void init(CombatEngineAPI battle) {
            if (active == null || active.done || active.rounds == 0) return;
            engine = (CombatEngine) battle;
            if (AppDriver.getInstance().getCurrentState() instanceof CombatState state)
                state.setShowDeploymentDialogOnStart(false);
            engine.setShowDeploymentDialog(false);
        }

        @Override public void advance(float amount, List<InputEventAPI> events) {
            if (engine == null || active.done || Global.getCurrentState() != GameState.COMBAT) return;
            try {
                if (step == 0) {
                    step++;
                    deploy();
                } else if (!engine.isPaused()) {
                    time += amount;
                    if (active.rounds == 2) {
                        if (step == 1 && time > .6f) {
                            step++;
                            active.check(!engine.isEntityInPlay(cores.get("separate")), "second core retreat");
                            retreat(frames.get("separate"));
                            ShipAPI doomed = cores.get("frameFirst");
                            doomed.setRetreating(true, true);
                            destroy(doomed);
                            destroy(cores.get("lostLater"));
                            destroy(cores.get("recoverBoth"));
                        } else if (step == 2 && time > 3f) {
                            step++;
                            active.check(!cores.get("frameFirst").isAlive(), "second core kill");
                            finish();
                        }
                        return;
                    }
                    if (step == 1 && time > .6f) {
                        step++;
                        for (String name : List.of("frameFirst", "lost")) retreat(frames.get(name));
                        retreat(cores.get("coreFirst"));
                        active.publish("retreat");
                    } else if (step == 2 && time > 1.2f) {
                        step++;
                        active.check(!engine.isEntityInPlay(cores.get("coreFirst")), "core still deployed");
                        active.check(!engine.isEntityInPlay(frames.get("frameFirst")), "frame still deployed");
                        active.check(!engine.isEntityInPlay(frames.get("lost")), "frame still deployed at core kill");
                        setHull(cores.get("frameFirst"), .32f);
                        destroy(cores.get("lost"));
                        // A destroyed member receives an extra native damage pass after saveStatus.
                        frames.get("emergency").getMutableStats().getBreakProb().modifyFlat("test_breakup", 1f);
                        frames.get("disabled").getMutableStats().getBreakProb().modifyMult("test_disable", 0f);
                        destroy(frames.get("emergency"));
                        destroy(frames.get("disabled"));
                        for (String name : KEEP) {
                            frames.get(name).getMutableStats().getBreakProb().modifyMult("test_disable", 0f);
                            destroy(frames.get(name));
                        }
                        active.publish("late-damage");
                    } else if (step == 3 && time > 4.5f) {
                        step++;
                        active.check(!cores.get("lost").isAlive(), "missing core kill");
                        for (String name : EJECT_ON_LOSS)
                            active.check(cores.get(name).isAlive() && !frames.get(name).isAlive(), name + " did not eject");
                        for (String name : KEEP) {
                            var core = cores.get(name);
                            active.check(core.isAlive() && !frames.get(name).isAlive(), name + " did not eject");
                            active.beforeCr.put(name, core.getCurrentCR() > 0f ? core.getCurrentCR() : frames.get(name).getCurrentCR());
                        }
                        finish();
                    }
                }
            } catch (Exception | LinkageError e) { active.fail(e); }
        }

        private void finish() {
            active.publish("ending-" + active.rounds);
            engine.setDoNotEndCombat(false);
            engine.endCombat(.2f, FleetSide.PLAYER);
        }

        private void deploy() throws JSONException {
            if (!engine.isInCampaign() || engine.isSimulation()) throw new IllegalStateException("Expected real campaign");
            engine.setDoNotEndCombat(true);
            var our = engine.getFleetManager(0);
            var flagship = our.getReservesCopy().stream().filter(m -> "astral".equals(m.getHullId())).findFirst().orElseThrow();
            engine.setPlayerShipExternal(our.spawnFleetMember(flagship, new Vector2f(0, -3000), 90, 0));
            engine.setPaused(false);
            int i = 0;
            for (var entry : active.members.entrySet()) {
                String name = entry.getKey();
                var member = entry.getValue();
                if (active.rounds == 2 && !SURVIVORS.containsKey(name)) continue;
                int side = name.equals("enemy") ? 1 : 0;
                CombatFleetManagerAPI fleet = engine.getFleetManager(side);
                ShipAPI frame = fleet.getShipFor(member);
                if (frame == null) frame = fleet.spawnFleetMember(member,
                        new Vector2f(-3900 + i++ * 790, side == 0 ? -1200 : 3500), 90, 0);
                if (frame == null || frame.getFleetMember() != member ||
                        !member.getVariant().getModuleSlots().equals(List.of("AUX", "CORE")))
                    throw new IllegalStateException("Unexpected frame " + name + " " + member.getVariant().getModuleSlots());
                frame.setShipAI(null);
                if (DAMAGED.contains(name)) {
                    active.check(damaged(frame.getVariant()) && (FRAME + "_default_D").equals(frame.getHullSpec().getHullId()),
                            name + " did not deploy as an actual D-hull");
                    active.check(CompositeCampaignAPI.getExtraDeploymentPoints(frame.getVariant()) == 2f
                            && "soldier".equals(TransformAPI.getMode(frame)), name + " missing damaged frame rules");
                } else if (KEEP.contains(name)) {
                    String id = FRAME + "_keep";
                    if (name.equals("restore")) {
                        active.check(id.equals(frame.getHullSpec().getDParentHullId())
                                && DModManager.getNumDMods(frame.getVariant()) == 1, "missing D-mod on opted-in frame");
                        id += "_default_D";
                    }
                    active.check(id.equals(frame.getHullSpec().getHullId()), name + " wrong frame");
                } else {
                    active.check(FRAME.equals(frame.getHullSpec().getHullId()), name + " clean variant changed");
                }
                ShipAPI core = CompositeUnitAPI.getCore(frame);
                frames.put(name, frame);
                cores.put(name, core);
                if (active.rounds == 2) {
                    active.check(core != null && core.isAlive(), name + " missing on redeploy");
                    if (core == null) continue;
                    float armor = core.getArmorGrid().getArmorFraction(2, 3);
                    int ammo = missile(core).getAmmo();
                    active.check(close(core.getHullLevel(), SURVIVORS.get(name)) && close(armor, .35f) && ammo == 1,
                            name + " redeployed hp/armor/ammo: " + core.getHullLevel() + "/" + armor + "/" + ammo);
                    active.samples.put("redeployed-" + name, new JSONObject().put("hp", core.getHullLevel())
                            .put("armor", armor).put("ammo", ammo));
                    continue;
                }
                ShipAPI aux = frame.getChildModulesCopy().stream().filter(s -> s != core).findFirst().orElseThrow();
                setHull(aux, .81f);
                if (!EJECT_ON_LOSS.contains(name) && !KEEP.contains(name)) {
                    if (!CompositeUnitAPI.eject(frame)) throw new IllegalStateException("Eject " + name);
                    active.check(!member.getStatus().isDetached(2), "early campaign change " + name);
                    core.setShipAI(null);
                    if (name.equals("redocked") && !CompositeUnitAPI.requestRedock(core))
                        throw new IllegalStateException("Redock");
                }
                setHull(core, name.equals("frameFirst") ? .87f : SURVIVORS.getOrDefault(name, .68f));
                var grid = core.getArmorGrid();
                grid.setArmorValue(2, 3, grid.getMaxArmorInCell() * .35f);
                missile(core).setAmmo(1);
            }
            if (active.rounds == 2) {
                for (String name : KEEP) {
                    var member = active.retained.get(name);
                    if (!our.getReservesCopy().contains(member)) throw new IllegalStateException("missing reserve " + name);
                    var core = our.spawnFleetMember(member, new Vector2f(800 + KEEP.indexOf(name) * 900, -3200), 90, 0);
                    core.setShipAI(null);
                    cores.put(name, core);
                    active.check(close(core.getHullLevel(), .68f) && close(core.getArmorGrid().getArmorFraction(2, 3), .35f)
                            && missile(core).getAmmo() == 1, name + " failed independent redeployment");
                }
                setHull(cores.get("restore"), .47f);
                if (!active.failures.isEmpty()) {
                    active.done = true;
                } else {
                    for (String name : List.of("separate", "frameFirst")) {
                        if (!CompositeUnitAPI.eject(frames.get(name))) throw new IllegalStateException("Re-eject " + name);
                        cores.get(name).setShipAI(null);
                    }
                    setHull(cores.get("separate"), .42f);
                    var grid = cores.get("separate").getArmorGrid();
                    grid.setArmorValue(2, 3, grid.getMaxArmorInCell() * .15f);
                    retreat(cores.get("separate"));
                }
            }
            active.publish(active.rounds == 2 ? "redeployed" : "deployed");
        }

        private static WeaponAPI missile(ShipAPI ship) {
            return ship.getAllWeapons().stream().filter(w -> "WS 001".equals(w.getSlot().getId()) && w.usesAmmo()
                    && w.getAmmoPerSecond() <= 0).findFirst().orElseThrow();
        }

        private static void setHull(ShipAPI ship, float fraction) { ship.setHitpoints(fraction * ship.getMaxHitpoints()); }

        private void retreat(ShipAPI ship) {
            // Move to the friendly exit corridor. The fleet manager checks the
            // boundary and decides when to remove and save this ship.
            ship.getLocation().y = -engine.getMapHeight() * .5f - 700f;
            ship.getVelocity().set(0, -200);
            ship.setRetreating(true, true);
        }

        private void destroy(ShipAPI ship) {
            engine.applyDamage(ship, ship.getLocation(), 1000000f, DamageType.OTHER, 0f, true, false, null);
        }
    }
}
