package io.github.horonet.net.device;

import com.mojang.authlib.GameProfile;
import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.terminal.HoroRegistry;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

/**
 * Network relay and block activator (CONTROL hosts).
 * <ul>
 *   <li>Relay: redstone 0..15 on all faces = max(steady level, 15 while a pulse runs).</li>
 *   <li>Activator: {@code use} right-clicks the faced block with an empty hand as a fake player that carries the
 *   owner's UUID / name (so protection mods see the owner); {@code on} / {@code off} set OPEN / POWERED / LIT of
 *   the faced block directly (only blocks tagged {@code horonet:activator_toggleable}); {@code pulse} = on, then off after the ticks.</li>
 * </ul>
 * Commands come from {@link Control} (network) or the CLI ({@link #control}).
 */
public class ActuatorBlockEntity extends NetDeviceBlockEntity {
    private static final int MAX_PULSE = io.github.horonet.net.config.ActuatorConfig.MAX_PULSE;
    /** Blocks the activator may switch with on / off / pulse (doors, trapdoors, fence gates, redstone lamp). */
    public static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> TOGGLEABLE =
            net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("horonet", "activator_toggleable"));
    private static final UUID FALLBACK = UUID.fromString("6f0b3c2a-4f5e-4c39-9a51-686f726f6e65");
    private static final BooleanProperty[] SWITCHES = {
            BlockStateProperties.OPEN, BlockStateProperties.POWERED, BlockStateProperties.LIT};

    /** Ticks left of the running pulse (relay: output 15; activator: then "off"). */
    private int pulseLeft;
    /** Times the activator was used (shown in sync). */
    private int uses;

    public ActuatorBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.ACTUATOR_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ ticking / output

    @Override
    public void serverTick() {
        if (pulseLeft > 0) {
            pulseLeft--;
            if (pulseLeft == 0) {
                setChanged();
                if (kind == Kind.ACTIVATOR && level instanceof ServerLevel sl) {
                    setFaced(sl, false);
                }
            }
        }
        if (kind == Kind.RELAY) {
            setRedstone(desiredOutput());
        }
    }

    private int desiredOutput() {
        int steady = actuator != null ? actuator.level : 0;
        return Math.max(steady, pulseLeft > 0 ? 15 : 0);
    }

    @Override
    public int power() {
        return kind == Kind.RELAY ? redstone : 0;
    }

    // ------------------------------------------------------------------ commands

    /**
     * Runs one actuator line (relay: on / off / toggle / pulse [t] / set N / set pulse T; activator: use / on /
     * off / pulse [t]). English result; failures start with "%".
     */
    public String control(String line) {
        if (!(level instanceof ServerLevel sl) || actuator == null) {
            return "% Not ready";
        }
        String[] w = line.trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (w.length == 0 || w[0].isEmpty()) {
            return "% Incomplete command.";
        }
        return kind == Kind.RELAY ? relay(w) : activator(sl, w);
    }

    private String relay(String[] w) {
        switch (w[0]) {
            case "on" -> setLevel(15);
            case "off" -> {
                pulseLeft = 0;
                setLevel(0);
            }
            case "toggle" -> setLevel(actuator.level > 0 ? 0 : 15);
            case "pulse" -> {
                Integer t = w.length > 1 ? number(w[1], 1, MAX_PULSE) : Integer.valueOf(actuator.pulseTicks);
                if (t == null) {
                    return "% Invalid input: pulse 1..1200 ticks";
                }
                pulseLeft = t;
                setChanged();
                setRedstone(desiredOutput());
                return "pulse " + t + " ticks";
            }
            case "set" -> {
                if (w.length > 2 && w[1].equals("pulse")) {
                    Integer t = number(w[2], 1, MAX_PULSE);
                    if (t == null) {
                        return "% Invalid input: set pulse 1..1200";
                    }
                    actuator.pulseTicks = t;
                    setChanged();
                    return "pulse length " + t + " ticks";
                }
                Integer n = w.length > 1 ? number(w[1], 0, 15) : null;
                if (n == null) {
                    return "% Invalid input: set 0..15";
                }
                setLevel(n);
            }
            default -> {
                return "% Unknown command: " + w[0] + " (on, off, toggle, pulse, set)";
            }
        }
        return "output " + desiredOutput();
    }

    private void setLevel(int n) {
        actuator.level = Math.max(0, Math.min(15, n));
        setChanged();
        setRedstone(desiredOutput());
    }

    private String activator(ServerLevel sl, String[] w) {
        switch (w[0]) {
            case "use" -> {
                return use(sl);
            }
            case "on", "off" -> {
                pulseLeft = 0;
                return setFaced(sl, w[0].equals("on"));
            }
            case "pulse" -> {
                Integer t = w.length > 1 ? number(w[1], 1, MAX_PULSE) : Integer.valueOf(actuator.pulseTicks);
                if (t == null) {
                    return "% Invalid input: pulse 1..1200 ticks";
                }
                String r = setFaced(sl, true);
                if (!Control.failed(r)) {
                    pulseLeft = t;
                    setChanged();
                    return r + ", off in " + t + " ticks";
                }
                return r;
            }
            case "set" -> {
                if (w.length > 2 && w[1].equals("pulse")) {
                    Integer t = number(w[2], 1, MAX_PULSE);
                    if (t == null) {
                        return "% Invalid input: set pulse 1..1200";
                    }
                    actuator.pulseTicks = t;
                    setChanged();
                    return "pulse length " + t + " ticks";
                }
                return "% Invalid input: set pulse TICKS";
            }
            default -> {
                return "% Unknown command: " + w[0] + " (use, on, off, pulse)";
            }
        }
    }

    private static Integer number(String s, int min, int max) {
        try {
            int v = Integer.parseInt(s);
            return v >= min && v <= max ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ activator

    public Direction facing() {
        BlockState s = getBlockState();
        return s.hasProperty(DirectionalDeviceBlock.FACING) ? s.getValue(DirectionalDeviceBlock.FACING) : Direction.NORTH;
    }

    private BlockPos target() {
        return worldPosition.relative(facing());
    }

    private String blockName(BlockState st) {
        return BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
    }

    /** A fake player standing in the activator, looking at the faced block, empty-handed. */
    private FakePlayer fakePlayer(ServerLevel sl) {
        UUID id = owner() != null ? owner() : FALLBACK;
        String name = ownerName().isEmpty() ? "[HoroNet]" : ownerName();
        FakePlayer fp = FakePlayerFactory.get(sl, new GameProfile(id, name));
        Direction f = facing();
        Vec3 c = Vec3.atCenterOf(worldPosition);
        float pitch = f == Direction.UP ? -90f : f == Direction.DOWN ? 90f : 0f;
        float yaw = f.getAxis().isHorizontal() ? f.toYRot() : 0f;
        fp.moveTo(c.x, c.y - fp.getEyeHeight(), c.z, yaw, pitch);
        fp.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        fp.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        fp.setShiftKeyDown(false);
        return fp;
    }

    /** Right-click on the faced block with an empty hand. */
    private String use(ServerLevel sl) {
        BlockPos t = target();
        if (!sl.isLoaded(t)) {
            return "% The block in front is not loaded";
        }
        BlockState st = sl.getBlockState(t);
        if (st.isAir()) {
            return "% Nothing in front of the activator";
        }
        FakePlayer fp = fakePlayer(sl);
        Direction f = facing();
        Vec3 hitVec = Vec3.atCenterOf(t).relative(f.getOpposite(), 0.5);
        BlockHitResult hit = new BlockHitResult(hitVec, f.getOpposite(), t, false);
        InteractionResult r;
        try {
            r = fp.gameMode.useItemOn(fp, sl, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
        } catch (RuntimeException e) {
            return "% " + blockName(st) + " refused: " + e.getClass().getSimpleName();
        } finally {
            fp.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (fp.containerMenu != fp.inventoryMenu) {
            fp.closeContainer(); // a fake player never keeps a menu open
        }
        uses++;
        setChanged();
        spark(sl);
        return r.consumesAction() ? "used " + blockName(sl.getBlockState(t)) : "% " + blockName(st) + " did nothing";
    }

    /** on / off: OPEN, POWERED or LIT of the faced block (doors, buttons and levers the vanilla way). */
    private String setFaced(ServerLevel sl, boolean on) {
        BlockPos t = target();
        if (!sl.isLoaded(t)) {
            return "% The block in front is not loaded";
        }
        BlockState st = sl.getBlockState(t);
        if (!st.is(TOGGLEABLE)) {
            return "% " + blockName(st) + " not supported, use \"use\"";
        }
        for (BooleanProperty p : SWITCHES) {
            if (!st.hasProperty(p)) {
                continue;
            }
            String name = blockName(st) + " " + (on ? "on" : "off");
            if (st.getValue(p) == on) {
                return name + " (already)";
            }
            if (st.getBlock() instanceof DoorBlock door) {
                door.setOpen(null, sl, st, t, on);
            } else if (st.getBlock() instanceof LeverBlock lever) {
                lever.pull(st, sl, t, null);
            } else if (st.getBlock() instanceof ButtonBlock button) {
                if (!on) {
                    return name + " (buttons release by themselves)";
                }
                button.press(st, sl, t, null);
            } else {
                sl.setBlock(t, st.setValue(p, on), 3);
                sl.updateNeighborsAt(t, st.getBlock());
                sl.gameEvent(null, on ? GameEvent.BLOCK_ACTIVATE : GameEvent.BLOCK_DEACTIVATE, t);
            }
            spark(sl);
            return name;
        }
        return "% " + blockName(st) + " has no on/off state, try: use";
    }

    private void spark(ServerLevel sl) {
        Direction f = facing();
        Vec3 c = Vec3.atCenterOf(worldPosition).relative(f, 0.55);
        sl.sendParticles(ParticleTypes.ELECTRIC_SPARK, c.x, c.y, c.z, 4, 0.15, 0.15, 0.15, 0.02);
    }

    // ------------------------------------------------------------------ saving / sync

    @Override
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("pulse", pulseLeft);
        tag.putInt("uses", uses);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        pulseLeft = Math.max(0, Math.min(MAX_PULSE, tag.getInt("pulse")));
        uses = Math.max(0, tag.getInt("uses"));
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag a = new CompoundTag();
        a.putInt("output", power());
        a.putInt("pulseLeft", pulseLeft);
        if (kind == Kind.ACTIVATOR) {
            a.putInt("uses", uses);
            if (level != null && level.isLoaded(target())) {
                a.putString("block", BuiltInRegistries.BLOCK.getKey(level.getBlockState(target()).getBlock()).toString());
            }
        }
        tag.put("actuator", a);
    }
}
