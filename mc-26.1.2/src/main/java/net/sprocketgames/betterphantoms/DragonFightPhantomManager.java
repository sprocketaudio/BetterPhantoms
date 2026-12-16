package net.sprocketgames.betterphantoms;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

public final class DragonFightPhantomManager {
    private static final int WAVE_DELAY_TICKS = 20;
    private static final int DRAGON_ARENA_RADIUS = 196;
    private static final int PHANTOM_TARGET_RADIUS_SQR = 160 * 160;
    private static final int PHANTOM_SPAWN_OFFSET = 10;
    private static final int PHANTOM_SPAWN_MIN_Y_OFFSET = 10;
    private static final int PHANTOM_SPAWN_Y_RANGE = 8;
    public static final String FIGHT_PHANTOM_TAG = BetterPhantomsMod.MOD_ID + ":dragon_fight_wave";
    public static final String FRENZY_PHANTOM_TAG = BetterPhantomsMod.MOD_ID + ":dragon_fight_frenzy";
    private static final String DRAGON_ID = BetterPhantomsMod.MOD_ID + ":dragon_id";
    private static final String FRENZY_UNTIL = BetterPhantomsMod.MOD_ID + ":frenzy_until";
    private static final Map<ServerLevel, FightState> STATES = new HashMap<>();

    private DragonFightPhantomManager() {
    }

    public static void onCrystalDestroyed(EnderDragonFight fight, EndCrystal crystal, @Nullable DamageSource source) {
        if (!Config.enableDragonFightPhantomWaves) {
            return;
        }

        if (!(crystal.level() instanceof ServerLevel level)) {
            return;
        }

        if (!level.dimension().equals(Level.END) || !isArenaCrystal(crystal.blockPosition())) {
            return;
        }

        if (!isPlayerCausedCrystalDestruction(source)) {
            return;
        }

        if (!isDragonFightActive(level, fight)) {
            return;
        }

        int waveSize = getWaveSize(level.getRandom(), fight.aliveCrystals());
        FightState state = stateFor(level, fight.dragonUUID());
        if (waveSize > 0) {
            int spawnTick = level.getServer().getTickCount() + WAVE_DELAY_TICKS;
            state.pendingWaves.add(new PendingWave(crystal.blockPosition(), spawnTick, waveSize));
        }

        if (fight.aliveCrystals() == 0) {
            applyFrenzy(level, state, crystal.blockPosition());
        }
    }

    private static FightState stateFor(ServerLevel level, UUID dragonId) {
        FightState current = STATES.get(level);
        if (current == null || !current.dragonId.equals(dragonId)) {
            if (current != null) {
                current.trackedPhantoms.values().forEach(DragonFightPhantomManager::clearFight);
            }
            current = new FightState(dragonId);
            STATES.put(level, current);
        }
        return current;
    }

    // The dragon can still be loading when its phantoms join. Check the saved fight
    // identity without looking up entities or loading any chunks from the join event.
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof Phantom phantom) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (!phantom.entityTags().contains(FIGHT_PHANTOM_TAG)) {
            if (phantom.entityTags().contains(FRENZY_PHANTOM_TAG)) {
                clearFrenzy(phantom);
            }
            return;
        }

        EnderDragonFight fight = level.getDragonFight();
        if (!Config.enableDragonFightPhantomWaves || !level.dimension().equals(Level.END)
                || fight == null || fight.dragonKilled || fight.dragonUUID() == null
                || !fight.dragonUUID().toString().equals(phantom.getPersistentData().getStringOr(DRAGON_ID, ""))) {
            clearFight(phantom);
            return;
        }

        FightState state = stateFor(level, fight.dragonUUID());
        if (state.trackedPhantoms.size() >= Config.activeFightPhantomCap) {
            // Preserve returning entities, including named ones, without granting extra wave slots.
            clearFight(phantom);
            return;
        }
        state.trackedPhantoms.put(phantom.getUUID(), phantom);
        expireFrenzy(phantom, level.getGameTime());
    }

    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof Phantom phantom && event.getLevel() instanceof ServerLevel level) {
            FightState state = STATES.get(level);
            if (state != null) {
                state.trackedPhantoms.remove(phantom.getUUID(), phantom);
            }
        }
    }

    public static void onServerTickPost(ServerTickEvent.Post event) {
        int serverTick = event.getServer().getTickCount();
        Iterator<Map.Entry<ServerLevel, FightState>> stateIterator = STATES.entrySet().iterator();
        while (stateIterator.hasNext()) {
            var entry = stateIterator.next();
            ServerLevel level = entry.getKey();
            FightState state = entry.getValue();
            EnderDragonFight fight = level.getDragonFight();
            if (!Config.enableDragonFightPhantomWaves || fight == null || fight.dragonKilled
                    || !state.dragonId.equals(fight.dragonUUID())) {
                state.trackedPhantoms.values().forEach(DragonFightPhantomManager::clearFight);
                stateIterator.remove();
                continue;
            }

            refreshTrackedPhantoms(level, state);
            Iterator<PendingWave> waveIterator = state.pendingWaves.iterator();
            while (waveIterator.hasNext()) {
                PendingWave wave = waveIterator.next();
                if (wave.spawnTick <= serverTick) {
                    if (isDragonFightActive(level, fight)) {
                        spawnWave(level, state, wave);
                    }
                    waveIterator.remove();
                }
            }
            if (state.pendingWaves.isEmpty() && state.trackedPhantoms.isEmpty()) {
                stateIterator.remove();
            }
        }
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        STATES.clear();
    }

    private static boolean isDragonFightActive(ServerLevel level, EnderDragonFight fight) {
        if (fight == null) {
            return false;
        }

        UUID dragonUuid = fight.dragonUUID();
        if (dragonUuid == null) {
            return false;
        }

        Entity dragonEntity = level.getEntity(dragonUuid);
        return dragonEntity instanceof EnderDragon dragon && dragon.isAlive();
    }

    private static boolean isArenaCrystal(BlockPos crystalPos) {
        return crystalPos.distSqr(BlockPos.ZERO) <= (long) DRAGON_ARENA_RADIUS * DRAGON_ARENA_RADIUS;
    }

    private static boolean isPlayerCausedCrystalDestruction(@Nullable DamageSource source) {
        if (source == null) {
            return false;
        }

        Entity attacker = source.getEntity();
        if (attacker instanceof ServerPlayer) {
            return true;
        }

        Entity direct = source.getDirectEntity();
        return direct instanceof ServerPlayer;
    }

    private static int getWaveSize(RandomSource random, int crystalsRemaining) {
        int min = Math.max(0, Config.phantomsPerCrystalWaveMin);
        int max = Math.max(min, Config.phantomsPerCrystalWaveMax);
        int waveSize = Mth.nextInt(random, min, max);

        if (crystalsRemaining <= 4 && random.nextFloat() < 0.5F) {
            waveSize = Math.min(max, waveSize + 1);
        }

        return waveSize;
    }

    private static void refreshTrackedPhantoms(ServerLevel level, FightState state) {
        Iterator<Phantom> phantoms = state.trackedPhantoms.values().iterator();
        while (phantoms.hasNext()) {
            Phantom phantom = phantoms.next();
            if (!phantom.isAlive() || !phantom.entityTags().contains(FIGHT_PHANTOM_TAG)) {
                phantoms.remove();
            } else {
                expireFrenzy(phantom, level.getGameTime());
            }
        }
    }

    private static long frenzyDeadline(Phantom phantom) {
        return phantom.getPersistentData().getLongOr(FRENZY_UNTIL, 0L);
    }

    static boolean isFrenzied(Phantom phantom) {
        return phantom.entityTags().contains(FRENZY_PHANTOM_TAG)
                && frenzyDeadline(phantom) > phantom.level().getGameTime();
    }

    private static void expireFrenzy(Phantom phantom, long now) {
        if (phantom.entityTags().contains(FRENZY_PHANTOM_TAG) && frenzyDeadline(phantom) <= now) {
            clearFrenzy(phantom);
        }
    }

    private static void clearFrenzy(Phantom phantom) {
        if (phantom.removeTag(FRENZY_PHANTOM_TAG)) {
            phantom.removeEffect(MobEffects.GLOWING);
        }
        phantom.getPersistentData().remove(FRENZY_UNTIL);
    }

    private static void clearFight(Phantom phantom) {
        clearFrenzy(phantom);
        phantom.removeTag(FIGHT_PHANTOM_TAG);
        phantom.getPersistentData().remove(DRAGON_ID);
    }

    private static void spawnWave(ServerLevel level, FightState state, PendingWave wave) {
        int currentActive = state.trackedPhantoms.size();
        int slotsRemaining = Math.max(0, Config.activeFightPhantomCap - currentActive);
        int phantomsToSpawn = Math.min(wave.size, slotsRemaining);

        if (phantomsToSpawn <= 0) {
            return;
        }

        for (int i = 0; i < phantomsToSpawn; i++) {
            spawnFightPhantom(level, state, wave.origin);
        }
    }

    private static void spawnFightPhantom(ServerLevel level, FightState state, BlockPos origin) {
        Phantom phantom = EntityType.PHANTOM.create(level, EntitySpawnReason.EVENT);
        if (phantom == null) {
            return;
        }

        RandomSource random = level.getRandom();
        BlockPos spawnPos = origin.offset(
                Mth.nextInt(random, -PHANTOM_SPAWN_OFFSET, PHANTOM_SPAWN_OFFSET),
                PHANTOM_SPAWN_MIN_Y_OFFSET + random.nextInt(PHANTOM_SPAWN_Y_RANGE),
                Mth.nextInt(random, -PHANTOM_SPAWN_OFFSET, PHANTOM_SPAWN_OFFSET)
        );

        phantom.snapTo(
                spawnPos.getX() + 0.5D,
                spawnPos.getY() + 0.5D,
                spawnPos.getZ() + 0.5D,
                random.nextFloat() * 360.0F,
                0.0F
        );
        phantom.finalizeSpawn(level, level.getCurrentDifficultyAt(spawnPos), EntitySpawnReason.EVENT, null);
        EndPhantomSpawnController.applyPhantomHealthTuning(phantom, Config.dragonFightPhantomHealthMultiplier);
        phantom.addTag(FIGHT_PHANTOM_TAG);
        phantom.getPersistentData().putString(DRAGON_ID, state.dragonId.toString());

        ServerPlayer target = findNearestTarget(level, phantom);
        if (target != null) {
            phantom.setTarget(target);
        }

        if (!level.addFreshEntity(phantom)) {
            state.trackedPhantoms.remove(phantom.getUUID(), phantom);
        }
    }

    private static ServerPlayer findNearestTarget(ServerLevel level, Phantom phantom) {
        ServerPlayer closest = null;
        double closestDist = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || player.isCreative()) {
                continue;
            }

            double dist = player.distanceToSqr(phantom);
            if (dist > PHANTOM_TARGET_RADIUS_SQR || dist >= closestDist) {
                continue;
            }

            closestDist = dist;
            closest = player;
        }

        return closest;
    }

    private static void applyFrenzy(ServerLevel level, FightState state, BlockPos crystalPos) {
        int frenzyDurationTicks = Math.max(1, Config.frenzyDurationSeconds) * 20;
        long frenzyExpiresAt = level.getGameTime() + frenzyDurationTicks;
        refreshTrackedPhantoms(level, state);
        for (Phantom phantom : state.trackedPhantoms.values()) {
            phantom.addEffect(new MobEffectInstance(MobEffects.GLOWING, frenzyDurationTicks, 0, false, false, false));
            phantom.addTag(FRENZY_PHANTOM_TAG);
            phantom.getPersistentData().putLong(FRENZY_UNTIL, frenzyExpiresAt);
        }

        level.playSound(
                null,
                crystalPos,
                SoundEvents.ENDER_DRAGON_GROWL,
                SoundSource.HOSTILE,
                0.9F,
                1.1F
        );
    }

    private static final class FightState {
        private final UUID dragonId;
        private final Map<UUID, Phantom> trackedPhantoms = new HashMap<>();
        private final List<PendingWave> pendingWaves = new ArrayList<>();

        private FightState(UUID dragonId) {
            this.dragonId = dragonId;
        }
    }

    private record PendingWave(BlockPos origin, int spawnTick, int size) {
    }
}
