package net.sprocketgames.betterphantoms;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

public final class EndPhantomSpawnController {
    private static final int SPAWN_WEIGHT_SCALE = 200;
    private static final int BASE_SPAWN_BONUS_WEIGHT = 4;
    private static final int END_CITY_BONUS_RADIUS_CHUNKS = 4;
    private static final int END_CITY_BONUS_RADIUS_BLOCKS = END_CITY_BONUS_RADIUS_CHUNKS * 16;
    private static final int GENERAL_LOCAL_CAP = 2;
    private static final int END_CITY_LOCAL_CAP = 10;
    private static final int END_CITY_ESCORT_MIN = 3;
    private static final int END_CITY_ESCORT_MAX = 4;
    private static final double GENERAL_PAIR_CHANCE = 0.35D;
    private static final double END_CITY_LOW_LAYER_SHARE = 0.34D;
    private static final int ESCORT_HORIZONTAL_OFFSET = 9;
    private static final int ESCORT_VERTICAL_MIN = 3;
    private static final int ESCORT_VERTICAL_RANGE = 6;
    private static final int NATURAL_SPAWN_MIN_RAISE = 18;
    private static final int NATURAL_SPAWN_HEIGHT_VARIANCE = 6;
    private static final String HEALTH_TUNED_TAG = BetterPhantomsMod.MOD_ID + ":health_tuned";
    static final String CITY_HIGH_LAYER_TAG = BetterPhantomsMod.MOD_ID + ":city_high_layer";
    static final String CITY_LOW_LAYER_TAG = BetterPhantomsMod.MOD_ID + ":city_low_layer";
    private static final int END_CITY_LOW_LAYER_MIN_OFFSET = -8;
    private static final int END_CITY_LOW_LAYER_MAX_OFFSET = 6;
    private static final int END_CITY_HIGH_LAYER_MIN_OFFSET = 34;
    private static final int END_CITY_HIGH_LAYER_MAX_OFFSET = 50;
    private static final Map<ServerLevel, LongSet> LOADED_CITIES = new HashMap<>();
    private static final TagKey<Structure> END_CITY_BONUS_ZONE = TagKey.create(
            Registries.STRUCTURE,
            Identifier.fromNamespaceAndPath(BetterPhantomsMod.MOD_ID, "end_city_bonus_zone")
    );

    private EndPhantomSpawnController() {
    }

    public static void onSpawnPlacementCheck(MobSpawnEvent.SpawnPlacementCheck event) {
        if (event.getEntityType() != EntityType.PHANTOM) {
            return;
        }

        EntitySpawnReason spawnType = event.getSpawnType();
        if (spawnType != EntitySpawnReason.NATURAL && spawnType != EntitySpawnReason.CHUNK_GENERATION) {
            return;
        }

        ServerLevel level = event.getLevel().getLevel();
        if (!level.dimension().equals(Level.END)) {
            return;
        }

        if (!Config.enableNaturalEndSpawningAfterDragonDeath || Config.generalEndSpawnWeight <= 0
                || !isNaturalEndSpawningWindowOpen(level)) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            return;
        }

        boolean nearEndCity = isNearEndCity(level, event.getPos());
        int localCap = nearEndCity ? END_CITY_LOCAL_CAP : GENERAL_LOCAL_CAP;
        int nearbyPhantoms = countPatrol(level, event.getPos(), null).total;
        if (nearbyPhantoms >= localCap) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            return;
        }

        int effectiveWeight = getEffectiveSpawnWeight(nearEndCity);
        if (effectiveWeight <= 0) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
            return;
        }

        int roll = event.getRandom().nextInt(SPAWN_WEIGHT_SCALE + 1);
        if (roll > effectiveWeight) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
        }
    }

    public static void onFinalizeSpawn(FinalizeSpawnEvent event) {
        if (!(event.getEntity() instanceof Phantom leader)) {
            return;
        }

        if (!(event.getLevel().getLevel() instanceof ServerLevel level)) {
            return;
        }

        if (!level.dimension().equals(Level.END)) {
            return;
        }

        EntitySpawnReason spawnType = event.getSpawnType();
        if (spawnType != EntitySpawnReason.NATURAL && spawnType != EntitySpawnReason.CHUNK_GENERATION) {
            return;
        }

        if (!Config.enableNaturalEndSpawningAfterDragonDeath || Config.generalEndSpawnWeight <= 0
                || !isNaturalEndSpawningWindowOpen(level)) {
            event.setSpawnCancelled(true);
            return;
        }

        boolean nearEndCity = isNearEndCity(level, leader.blockPosition());
        int localCap = nearEndCity ? END_CITY_LOCAL_CAP : GENERAL_LOCAL_CAP;
        PatrolCount nearby = countPatrol(level, leader.blockPosition(), leader);
        if (nearby.total >= localCap) {
            event.setSpawnCancelled(true);
            return;
        }

        int wingmates = getWingmateCount(level, nearEndCity);
        // The leader is still being finalised and has not joined the level yet.
        int spawnCount = Math.min(wingmates, localCap - nearby.total - 1);
        int totalGroup = spawnCount + 1;

        int lowLayerTargetCount = 0;
        int highLayerTargetCount = 0;
        if (nearEndCity) {
            LayerCount groupTargets = computeCityLayerTargets(totalGroup, nearby.low, nearby.high);
            lowLayerTargetCount = groupTargets.low;
            highLayerTargetCount = groupTargets.high;

            boolean leaderHighLayer = chooseLeaderHighLayer(level, lowLayerTargetCount, highLayerTargetCount);
            assignCityLayer(leader, leaderHighLayer);
            if (leaderHighLayer) {
                highLayerTargetCount = Math.max(0, highLayerTargetCount - 1);
            } else {
                lowLayerTargetCount = Math.max(0, lowLayerTargetCount - 1);
            }
        }

        liftToPatrolAltitude(level, leader);
        applyPhantomHealthTuning(leader);

        for (int i = 0; i < spawnCount; i++) {
            boolean highLayer = false;
            if (nearEndCity) {
                if (highLayerTargetCount > 0 && lowLayerTargetCount > 0) {
                    int totalRemaining = highLayerTargetCount + lowLayerTargetCount;
                    highLayer = level.getRandom().nextInt(totalRemaining) < highLayerTargetCount;
                } else if (highLayerTargetCount > 0) {
                    highLayer = true;
                }

                if (highLayer) {
                    highLayerTargetCount--;
                } else if (lowLayerTargetCount > 0) {
                    lowLayerTargetCount--;
                }
            }
            spawnWingmate(level, leader, event.getDifficulty(), nearEndCity ? Boolean.valueOf(highLayer) : null);
        }
    }

    private static boolean isNaturalEndSpawningWindowOpen(ServerLevel level) {
        EnderDragonFight dragonFight = level.getDragonFight();
        if (dragonFight == null || !dragonFight.hasPreviouslyKilledDragon()) {
            return false;
        }
        return !isDragonFightOrRespawnActive(level, dragonFight);
    }

    private static boolean isDragonFightOrRespawnActive(ServerLevel level, EnderDragonFight dragonFight) {
        if (dragonFight.aliveCrystals() > 0) {
            return true;
        }

        if (dragonFight.dragonUUID() == null) {
            return false;
        }

        Entity dragonEntity = level.getEntity(dragonFight.dragonUUID());
        return dragonEntity instanceof EnderDragon dragon && dragon.isAlive();
    }

    private static int getWingmateCount(ServerLevel level, boolean nearEndCity) {
        if (nearEndCity) {
            return Mth.nextInt(level.getRandom(), END_CITY_ESCORT_MIN, END_CITY_ESCORT_MAX);
        }

        return level.getRandom().nextDouble() < GENERAL_PAIR_CHANCE ? 1 : 0;
    }

    private static PatrolCount countPatrol(ServerLevel level, BlockPos center, @Nullable Phantom exclude) {
        // Count both patrol layers even when the incoming spawn is down on the island.
        AABB bounds = new AABB(center.getX() - 64, level.getMinY(), center.getZ() - 64,
                center.getX() + 65, level.getMaxY() + 1, center.getZ() + 65);
        int total = 0;
        int low = 0;
        int high = 0;
        for (Phantom phantom : level.getEntitiesOfClass(Phantom.class, bounds)) {
            if (!phantom.isAlive() || phantom == exclude) {
                continue;
            }
            total++;
            if (phantom.entityTags().contains(CITY_HIGH_LAYER_TAG)) {
                high++;
            } else if (phantom.entityTags().contains(CITY_LOW_LAYER_TAG)) {
                low++;
            }
        }
        return new PatrolCount(total, low, high);
    }

    private static void liftToPatrolAltitude(ServerLevel level, Phantom phantom) {
        double oldX = phantom.getX();
        double oldY = phantom.getY();
        double oldZ = phantom.getZ();
        float oldYRot = phantom.getYRot();
        float oldXRot = phantom.getXRot();

        int minY = level.getMinY() + 16;
        int maxY = level.getMaxY() - 10;
        int baseAltitude = Mth.clamp(
                Math.max(Config.highPatrolAltitude, phantom.getBlockY() + NATURAL_SPAWN_MIN_RAISE),
                minY,
                maxY
        );
        int targetY;
        if (phantom.entityTags().contains(CITY_HIGH_LAYER_TAG)) {
            targetY = Mth.clamp(
                    baseAltitude + Mth.nextInt(level.getRandom(), END_CITY_HIGH_LAYER_MIN_OFFSET, END_CITY_HIGH_LAYER_MAX_OFFSET),
                    minY,
                    maxY
            );
        } else if (phantom.entityTags().contains(CITY_LOW_LAYER_TAG)) {
            targetY = Mth.clamp(
                    baseAltitude + Mth.nextInt(level.getRandom(), END_CITY_LOW_LAYER_MIN_OFFSET, END_CITY_LOW_LAYER_MAX_OFFSET),
                    minY,
                    maxY
            );
        } else {
            targetY = Mth.clamp(
                    baseAltitude + Mth.nextInt(level.getRandom(), -NATURAL_SPAWN_HEIGHT_VARIANCE, NATURAL_SPAWN_HEIGHT_VARIANCE),
                    minY,
                    maxY
            );
        }

        phantom.snapTo(oldX, targetY + 0.5D, oldZ, oldYRot, oldXRot);
        if (!level.noCollision(phantom)) {
            phantom.snapTo(oldX, oldY, oldZ, oldYRot, oldXRot);
        }
    }

    private static void spawnWingmate(ServerLevel level, Phantom leader, DifficultyInstance difficulty, @Nullable Boolean highLayer) {
        Phantom wingmate = EntityType.PHANTOM.create(level, EntitySpawnReason.EVENT);
        if (wingmate == null) {
            return;
        }

        var random = level.getRandom();
        BlockPos leaderPos = leader.blockPosition();
        int offsetX = Mth.nextInt(random, -ESCORT_HORIZONTAL_OFFSET, ESCORT_HORIZONTAL_OFFSET);
        int offsetZ = Mth.nextInt(random, -ESCORT_HORIZONTAL_OFFSET, ESCORT_HORIZONTAL_OFFSET);
        int offsetY = ESCORT_VERTICAL_MIN + random.nextInt(ESCORT_VERTICAL_RANGE);
        BlockPos spawnPos = leaderPos.offset(offsetX, offsetY, offsetZ);

        wingmate.snapTo(
                spawnPos.getX() + 0.5D,
                spawnPos.getY() + 0.5D,
                spawnPos.getZ() + 0.5D,
                random.nextFloat() * 360.0F,
                0.0F
        );
        if (highLayer != null) {
            assignCityLayer(wingmate, highLayer.booleanValue());
        }
        wingmate.finalizeSpawn(level, difficulty, EntitySpawnReason.EVENT, null);
        liftToPatrolAltitude(level, wingmate);
        applyPhantomHealthTuning(wingmate);
        if (!level.noCollision(wingmate)) {
            return;
        }

        level.addFreshEntity(wingmate);
    }

    static void assignCityLayer(Phantom phantom, boolean highLayer) {
        phantom.removeTag(CITY_HIGH_LAYER_TAG);
        phantom.removeTag(CITY_LOW_LAYER_TAG);
        phantom.addTag(highLayer ? CITY_HIGH_LAYER_TAG : CITY_LOW_LAYER_TAG);
    }

    private static boolean chooseLeaderHighLayer(ServerLevel level, int lowRemaining, int highRemaining) {
        if (highRemaining <= 0 && lowRemaining > 0) {
            return false;
        }
        if (lowRemaining <= 0 && highRemaining > 0) {
            return true;
        }
        if (highRemaining == lowRemaining) {
            return level.getRandom().nextBoolean();
        }
        return highRemaining > lowRemaining;
    }

    private static LayerCount computeCityLayerTargets(int groupSize, int nearbyLow, int nearbyHigh) {
        int existingTagged = nearbyLow + nearbyHigh;
        int totalAfterSpawn = existingTagged + groupSize;
        int targetLowAfterSpawn = Mth.clamp((int) Math.round(totalAfterSpawn * END_CITY_LOW_LAYER_SHARE), 0, totalAfterSpawn);
        int lowNeeded = Mth.clamp(targetLowAfterSpawn - nearbyLow, 0, groupSize);
        int highNeeded = groupSize - lowNeeded;

        if (groupSize >= 3 && nearbyLow == 0 && lowNeeded == 0) {
            lowNeeded = 1;
            highNeeded = groupSize - 1;
        }
        if (groupSize >= 3 && nearbyHigh == 0 && highNeeded == 0) {
            highNeeded = 1;
            lowNeeded = groupSize - 1;
        }

        return new LayerCount(lowNeeded, highNeeded);
    }

    public static void applyPhantomHealthTuning(Phantom phantom) {
        applyPhantomHealthTuning(phantom, Config.phantomHealthMultiplier);
    }

    public static void applyPhantomHealthTuning(Phantom phantom, double configuredMultiplier) {
        if (phantom.entityTags().contains(HEALTH_TUNED_TAG)) {
            return;
        }

        AttributeInstance maxHealth = phantom.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth == null) {
            return;
        }

        double multiplier = Mth.clamp(configuredMultiplier, 0.25D, 1.0D);
        if (Math.abs(multiplier - 1.0D) < 0.0001D) {
            phantom.addTag(HEALTH_TUNED_TAG);
            return;
        }

        double tunedMax = Math.max(1.0D, maxHealth.getBaseValue() * multiplier);
        maxHealth.setBaseValue(tunedMax);
        phantom.setHealth((float) tunedMax);
        phantom.addTag(HEALTH_TUNED_TAG);
    }

    private static int getEffectiveSpawnWeight(boolean nearEndCity) {
        int baseWeight = Mth.clamp(Config.generalEndSpawnWeight, 0, SPAWN_WEIGHT_SCALE);
        if (baseWeight == 0) {
            return 0;
        }

        int tunedBaseWeight = Mth.clamp(baseWeight + BASE_SPAWN_BONUS_WEIGHT, 0, SPAWN_WEIGHT_SCALE);

        if (!nearEndCity) {
            return tunedBaseWeight;
        }

        int boosted = (int) Math.round(tunedBaseWeight * Math.max(0.0D, Config.endCitySpawnDensityMultiplier));
        return Mth.clamp(boosted, 0, SPAWN_WEIGHT_SCALE);
    }

    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Level.END)) {
            return;
        }

        var starts = event.getChunk().getAllStarts();
        if (starts.isEmpty()) {
            return;
        }
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var start : starts.values()) {
            if (start.isValid() && registry.wrapAsHolder(start.getStructure()).is(END_CITY_BONUS_ZONE)) {
                LOADED_CITIES.computeIfAbsent(level, key -> new LongOpenHashSet())
                        .add(event.getChunk().getPos().pack());
                return;
            }
        }
    }

    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            LongSet cities = LOADED_CITIES.get(level);
            if (cities != null) {
                cities.remove(event.getChunk().getPos().pack());
                if (cities.isEmpty()) {
                    LOADED_CITIES.remove(level);
                }
            }
        }
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        LOADED_CITIES.clear();
    }

    static boolean isNearEndCity(ServerLevel level, BlockPos pos) {
        LongSet cities = LOADED_CITIES.get(level);
        if (cities == null) {
            return false;
        }

        // Vanilla locates End Cities at the start chunk's minimum X and Z.
        // Probe at most 9 x 9 keys without requesting chunks or generating structures.
        int radius = END_CITY_BONUS_RADIUS_BLOCKS;
        for (int x = (pos.getX() - radius) >> 4; x <= (pos.getX() + radius) >> 4; x++) {
            for (int z = (pos.getZ() - radius) >> 4; z <= (pos.getZ() + radius) >> 4; z++) {
                if (cities.contains(ChunkPos.pack(x, z))) {
                    int dx = (x << 4) - pos.getX();
                    int dz = (z << 4) - pos.getZ();
                    if (dx * dx + dz * dz <= radius * radius) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private record PatrolCount(int total, int low, int high) {
    }

    private record LayerCount(int low, int high) {
    }
}
