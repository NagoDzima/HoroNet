package io.github.horonet.net.device;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.config.SensorConfig;
import io.github.horonet.terminal.HoroRegistry;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.GameEventTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * All nine sensors (the kind comes from the block). Every {@link #PERIOD} ticks a sensor measures and publishes
 * {@code value} (0..15), {@code raw} (count, light level, frequency, degrees...) and {@code active}. The value is
 * the comparator output; while active the sensor gives a redstone signal of 15 on all faces when
 * {@code redstoneOut} is on (the redstone input never does: it would read its own signal back).
 * Other devices read it over the network with TELEMETRY ({@link Telemetry}).
 *
 * <p>The sound sensor listens to vibrations like a sculk sensor: the BE is a {@link GameEventListener.Provider},
 * so vanilla registers the listener with the chunk (radius 8).
 */
public class SensorBlockEntity extends NetDeviceBlockEntity implements GameEventListener.Provider<SensorBlockEntity.SoundListener> {
    public static final int PERIOD = 10;
    public static final int SOUND_RADIUS = 8;
    public static final int SOUND_ACTIVE_TICKS = 20;
    /** Moving faster than this (blocks per tick) counts as motion. */
    public static final double MIN_SPEED = 0.05;
    private static final DustParticleOptions RED = new DustParticleOptions(new Vector3f(1f, 0.2f, 0.15f), 0.7f);

    /** Normalised value 0..15. */
    protected int value;
    /** Raw reading (count, light level, frequency...). */
    protected int raw;
    protected boolean active;

    private final SoundListener listener;
    private long soundUntil;
    private int soundFreq;
    /** Motion sensor: where each entity was at the previous measurement. */
    private Map<Integer, Vec3> lastSeen = new HashMap<>();

    public SensorBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.SENSOR_BE.get(), pos, state);
        listener = new SoundListener(new BlockPositionSource(pos));
    }

    public int value() {
        return value;
    }

    public int raw() {
        return raw;
    }

    public boolean active() {
        return active;
    }

    private SensorConfig cfg() {
        if (sensor == null) {
            sensor = new SensorConfig();
        }
        return sensor;
    }

    // ------------------------------------------------------------------ output

    @Override
    public int power() {
        return kind == Kind.REDSTONE_SENSOR ? 0 : redstone;
    }

    @Override
    public int comparator() {
        return value;
    }

    /** Publishes a measurement: comparator / redstone updates and particles only on change. */
    protected void publish(int v, int r, boolean a) {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        v = Mth.clamp(v, 0, 15);
        boolean valueChanged = v != value;
        boolean rising = a && !active;
        boolean changed = valueChanged || a != active;
        value = v;
        raw = r;
        active = a;
        if (changed) {
            setChanged(); // also tells comparators (BlockEntity.setChanged -> updateNeighbourForOutputSignal)
        }
        setRedstone(kind != Kind.REDSTONE_SENSOR && active && cfg().redstoneOut ? 15 : 0);
        if (rising) {
            Vec3 c = Vec3.atCenterOf(worldPosition);
            sl.sendParticles(ParticleTypes.ELECTRIC_SPARK, c.x, c.y + 0.55, c.z, 5, 0.25, 0.05, 0.25, 0.02);
        }
    }

    // ------------------------------------------------------------------ measuring

    @Override
    public void serverTick() {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        long t = sl.getGameTime();
        // spread sensors over the period so a field of them does not all scan in one tick
        if (Math.floorMod(t + worldPosition.hashCode(), PERIOD) != 0) {
            return;
        }
        if (!sl.isLoaded(worldPosition)) {
            return;
        }
        measure(sl, t);
        if (active && kind != Kind.REDSTONE_SENSOR && Math.floorMod(t / PERIOD, 4) == 0) {
            Vec3 c = Vec3.atCenterOf(worldPosition);
            sl.sendParticles(RED, c.x, c.y + 0.6, c.z, 1, 0.2, 0.02, 0.2, 0);
        }
    }

    private void measure(ServerLevel sl, long time) {
        switch (kind) {
            case SMOKE_SENSOR -> smoke(sl);
            case SOUND_SENSOR -> {
                if (time > soundUntil && active) {
                    publish(0, soundFreq, false);
                }
            }
            case MOTION_SENSOR -> motion(sl);
            case RAIN_SENSOR -> rain(sl);
            case LIGHT_SENSOR -> light(sl);
            case WATER_SENSOR -> water(sl);
            case TEMPERATURE_SENSOR -> temperature(sl);
            case PLAYER_SENSOR -> players(sl);
            case REDSTONE_SENSOR -> {
                int p = sl.getBestNeighborSignal(worldPosition);
                publish(p, p, p > 0);
            }
            default -> { }
        }
    }

    /** Fire, soul fire, lit campfires, lava and burning entities up to 8 blocks below, ±2 sideways. */
    private void smoke(ServerLevel sl) {
        int n = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int x = worldPosition.getX();
        int y = worldPosition.getY();
        int z = worldPosition.getZ();
        for (int dy = 1; dy <= 8; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    m.set(x + dx, y - dy, z + dz);
                    if (!sl.isLoaded(m)) {
                        continue;
                    }
                    BlockState s = sl.getBlockState(m);
                    if (s.isAir()) {
                        continue;
                    }
                    if (s.is(BlockTags.FIRE) || CampfireBlock.isLitCampfire(s) || s.getFluidState().is(FluidTags.LAVA)) {
                        n++;
                    }
                }
            }
        }
        AABB box = new AABB(x - 2, y - 8, z - 2, x + 3, y, z + 3);
        n += sl.getEntitiesOfClass(Entity.class, box, Entity::isOnFire).size();
        publish(Math.min(15, n), n, n > 0);
    }

    /** Living entities that moved faster than {@link #MIN_SPEED} since the last measurement. */
    private void motion(ServerLevel sl) {
        SensorConfig c = cfg();
        double r = c.radius;
        Vec3 centre = Vec3.atCenterOf(worldPosition);
        Map<Integer, Vec3> now = new HashMap<>();
        int n = 0;
        for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class, new AABB(worldPosition).inflate(r),
                e -> e.isAlive() && !e.isSpectator() && e.distanceToSqr(centre) <= r * r)) {
            if (c.playersOnly && !(e instanceof Player)) {
                continue;
            }
            Vec3 p = e.position();
            Vec3 before = lastSeen.get(e.getId());
            now.put(e.getId(), p);
            if (before != null && p.distanceTo(before) / PERIOD > MIN_SPEED) {
                n++;
            }
            if (now.size() >= 256) {
                break;
            }
        }
        lastSeen = now;
        publish(Math.min(15, n), n, n > 0);
    }

    /** 0 clear, 8 rain / snow, 15 thunder; needs open sky above and a biome with precipitation. */
    private void rain(ServerLevel sl) {
        BlockPos up = worldPosition.above();
        int v = 0;
        if (sl.isRaining() && sl.canSeeSky(up)
                && sl.getBiome(up).value().getPrecipitationAt(up) != Biome.Precipitation.NONE) {
            v = sl.isThundering() ? 15 : 8;
        }
        publish(v, v, v > 0);
    }

    /** Block light at the top face, or (sky mode) daylight like a daylight detector. */
    private void light(ServerLevel sl) {
        BlockPos up = worldPosition.above();
        int v;
        if (cfg().skyMode) {
            v = sl.getBrightness(LightLayer.SKY, up) - sl.getSkyDarken();
            float angle = sl.getSunAngle(1.0f);
            if (v > 0) {
                float target = angle < (float) Math.PI ? 0.0f : (float) (Math.PI * 2);
                angle += (target - angle) * 0.2f;
                v = Math.round(v * Mth.cos(angle));
            }
        } else {
            v = sl.getBrightness(LightLayer.BLOCK, up);
        }
        v = Mth.clamp(v, 0, 15);
        publish(v, v, v > 0);
    }

    /** Any fluid (water, flowing water, modded fluids) next to the sensor. */
    private void water(ServerLevel sl) {
        int wet = 0;
        for (Direction d : Direction.values()) {
            BlockPos p = worldPosition.relative(d);
            if (sl.isLoaded(p) && !sl.getFluidState(p).isEmpty()) {
                wet++;
            }
        }
        publish(wet > 0 ? 15 : 0, wet, wet > 0);
    }

    /**
     * Biome temperature in "degrees" (base temperature × 25) plus heat sources (+10 each: fire, lava, lit
     * campfires / furnaces, magma) and cold blocks (−5 each: ice, snow) within 2 blocks. value maps −15..52 to
     * 0..15; active when hot (value ≥ 12).
     */
    private void temperature(ServerLevel sl) {
        float base = sl.getBiome(worldPosition).value().getBaseTemperature();
        int deg = Math.round(base * 25f);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    m.setWithOffset(worldPosition, dx, dy, dz);
                    if ((dx | dy | dz) == 0 || !sl.isLoaded(m)) {
                        continue;
                    }
                    BlockState s = sl.getBlockState(m);
                    if (s.isAir()) {
                        continue;
                    }
                    if (s.is(BlockTags.FIRE) || CampfireBlock.isLitCampfire(s) || s.getFluidState().is(FluidTags.LAVA)
                            || s.is(Blocks.MAGMA_BLOCK)
                            || (s.getBlock() instanceof AbstractFurnaceBlock && s.getValue(AbstractFurnaceBlock.LIT))) {
                        deg += 10;
                    } else if (s.is(BlockTags.ICE) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW)) {
                        deg -= 5;
                    }
                }
            }
        }
        deg = Mth.clamp(deg, -100, 300);
        int v = Mth.clamp(Math.round((deg + 15) / 4.5f), 0, 15);
        publish(v, deg, v >= 12);
    }

    /** Players within the radius (optionally only the listed names). */
    private void players(ServerLevel sl) {
        SensorConfig c = cfg();
        double r = c.radius;
        Vec3 centre = Vec3.atCenterOf(worldPosition);
        int n = 0;
        for (ServerPlayer p : sl.players()) {
            if (p.isSpectator() || p.distanceToSqr(centre) > r * r) {
                continue;
            }
            if (!c.names.isEmpty()) {
                String name = p.getGameProfile().getName();
                if (c.names.stream().noneMatch(name::equalsIgnoreCase)) {
                    continue;
                }
            }
            n++;
        }
        publish(Math.min(15, n), n, n > 0);
    }

    // ------------------------------------------------------------------ sound

    @Override
    public SoundListener getListener() {
        return listener;
    }

    /** Vibrations within 8 blocks (sound sensor only); sneaking and wool-dampened sources are ignored like sculk. */
    public final class SoundListener implements GameEventListener {
        private final PositionSource source;

        SoundListener(PositionSource source) {
            this.source = source;
        }

        @Override
        public PositionSource getListenerSource() {
            return source;
        }

        @Override
        public int getListenerRadius() {
            return SOUND_RADIUS;
        }

        @Override
        public boolean handleGameEvent(ServerLevel level, Holder<GameEvent> event, GameEvent.Context context, Vec3 pos) {
            if (kind != Kind.SOUND_SENSOR || isRemoved() || !event.is(GameEventTags.VIBRATIONS)) {
                return false;
            }
            Entity src = context.sourceEntity();
            if (src != null && ((src.isSteppingCarefully() && event.is(GameEventTags.IGNORE_VIBRATIONS_SNEAKING))
                    || src.dampensVibrations())) {
                return false;
            }
            int f = VibrationSystem.getGameEventFrequency(event);
            if (f <= 0) {
                return false;
            }
            soundFreq = f;
            soundUntil = level.getGameTime() + SOUND_ACTIVE_TICKS;
            publish(f, f, true);
            return true;
        }
    }

    // ------------------------------------------------------------------ saving / sync

    @Override
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("value", value);
        tag.putInt("raw", raw);
        tag.putBoolean("active", active);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        value = Mth.clamp(tag.getInt("value"), 0, 15);
        raw = tag.getInt("raw");
        active = tag.getBoolean("active");
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag s = new CompoundTag();
        s.putInt("value", value);
        s.putInt("raw", raw);
        s.putBoolean("active", active);
        s.putString("unit", unit(kind));
        tag.put("sensor", s);
    }

    /** What raw means, for screens: count, level, frequency, degrees, faces, power. */
    public static String unit(Kind kind) {
        return switch (kind) {
            case SMOKE_SENSOR, MOTION_SENSOR, PLAYER_SENSOR -> "count";
            case SOUND_SENSOR -> "frequency";
            case RAIN_SENSOR, LIGHT_SENSOR -> "level";
            case WATER_SENSOR -> "faces";
            case TEMPERATURE_SENSOR -> "degrees";
            case REDSTONE_SENSOR -> "power";
            default -> "";
        };
    }
}
