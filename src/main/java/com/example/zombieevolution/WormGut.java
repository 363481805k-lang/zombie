package com.example.zombieevolution;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

// The last act: the dying worm swallows its killer, who has to burn it from the inside
class WormGut {
    private static final String SEAT = "bloomGutSeat", SWORD = "bloomGutSword";
    private static final int STAB = 20, LAND = 90, TIME = 20 * 15, BURN = 100;
    private static final Map<UUID, WormGut> inside = new HashMap<>();
    static final int EATEN = 0, FALL = 1, BURNING = 2; // the three filmed parts
    private static final int GULP = 34;

    public record Scene(int kind, int length, int worm, BlockPos base) implements CustomPacketPayload {
        static final Type<Scene> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "sandworm_gut"));
        static final StreamCodec<RegistryFriendlyByteBuf, Scene> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Scene::kind, ByteBufCodecs.VAR_INT, Scene::length,
                ByteBufCodecs.VAR_INT, Scene::worm, BlockPos.STREAM_CODEC, Scene::base, Scene::new);

        @Override
        public Type<Scene> type() {
            return TYPE;
        }
    }

    private int wormId;

    private void film(ServerPlayer player, int kind, int length) {
        PacketDistributor.sendToPlayer(player, new Scene(kind, length, wormId, base));
    }

    private UUID victim;
    private BlockPos base, core; // middle of the stomach floor, and the thing to burn
    private Vec3 back; // where the player was when it swallowed them
    private ItemStack sword = ItemStack.EMPTY; // taken from the player, stuck in the wall
    private Entity seat, blade;
    private int t, burn;
    private boolean lost; // player died, left, or the world was reloaded
    boolean over; // the worm is done with this
    boolean preview; // /cutscene: a stand-in worm, nothing is lost and it plays by itself

    static void register() {
        NeoForge.EVENT_BUS.addListener((EntityMountEvent e) -> { // no hopping off mid fall
            if (e.isDismounting() && e.getEntityBeingMounted().getTags().contains(SEAT)
                    && e.getEntityMounting().isAlive()) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((BlockEvent.BreakEvent e) -> {
            if (inside.containsKey(e.getPlayer().getUUID())) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((LivingIncomingDamageEvent e) -> {
            if (inside.containsKey(e.getEntity().getUUID())
                    && !e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickBlock e) -> {
            WormGut gut = inside.get(e.getEntity().getUUID());
            if (gut == null) return;
            e.setCanceled(true);
            if (gut.t >= LAND && e.getEntity() instanceof ServerPlayer player
                    && e.getPos().distSqr(gut.core) <= 2) gut.ignite(player);
        });
    }

    // Plays the whole thing with a temporary worm, no fight needed
    static boolean watch(ServerPlayer player) {
        if (inside.containsKey(player.getUUID())) return false;
        ServerLevel level = player.serverLevel();
        Sandworm worm = Sandworm.TYPE.get().create(level);
        if (worm == null) return false;
        Vec3 ahead = Vec3.directionFromRotation(0, player.getYRot()).scale(16);
        BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                BlockPos.containing(player.position().add(ahead)));
        worm.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, player.getYRot() + 180, 0);
        level.addFreshEntity(worm);
        worm.preview(player);
        return true;
    }

    static WormGut swallow(Sandworm worm, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        WormGut gut = new WormGut();
        gut.victim = player.getUUID();
        gut.back = player.position();
        gut.base = new BlockPos(worm.getBlockX(), level.getMaxBuildHeight() - 60, worm.getBlockZ());
        gut.build(level);
        inside.put(gut.victim, gut);
        player.stopRiding();
        gut.t = -GULP;
        gut.wormId = worm.getId();
        gut.film(player, EATEN, GULP);
        sound(player, SoundEvents.ENDER_DRAGON_GROWL, 0.5F);
        return gut;
    }

    // Down the throat, riding an unseen seat
    private void enter(ServerLevel level, ServerPlayer player) {
        WormGut gut = this;
        film(player, FALL, LAND);
        Vec3 top = Vec3.atBottomCenterOf(gut.base).add(1.5, 26, 0);
        player.teleportTo(level, top.x, top.y, top.z, -90, 20); // facing the wall
        gut.seat = EntityType.ARMOR_STAND.create(level);
        gut.seat.moveTo(top.x, top.y, top.z);
        gut.seat.setNoGravity(true);
        gut.seat.setInvisible(true);
        gut.seat.setInvulnerable(true);
        gut.seat.addTag(SEAT);
        level.addFreshEntity(gut.seat);
        player.startRiding(gut.seat, true);
        sound(player, SoundEvents.PLAYER_BURP, 0.4F);
        player.displayClientMessage(Component.literal("\u00a7cThe Bloom Worm swallows you whole!"), true);
    }

    void tick(Sandworm worm) {
        ServerLevel level = (ServerLevel) worm.level();
        if (burn > 0) {
            burning(worm, level);
            return;
        }
        inside.put(victim, this);
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(victim);
        if (player == null || !player.isAlive()) {
            lost = true;
            return;
        }
        if (lost || player.level() != level) {
            release(level, player);
            worm.escapedGut();
            over = true;
            return;
        }
        t++;
        if (preview && t == LAND + 40) { // nobody has to hunt for the core
            ignite(player);
            return;
        }
        if (t < 0) return;
        if (t == 0) {
            enter(level, player);
        } else if (t < LAND) {
            fall(level, player);
        } else if (t == LAND) {
            dropSeat(player);
            Vec3 floor = Vec3.atBottomCenterOf(base.above());
            player.teleportTo(level, floor.x, floor.y, floor.z, player.getYRot(), 0);
            player.resetFallDistance();
            sound(player, SoundEvents.SLIME_BLOCK_FALL, 0.6F);
            player.displayClientMessage(Component.literal("\u00a76Find the core and right-click it to burn it!"), false);
        } else if (t >= LAND + TIME) {
            release(level, player);
            player.displayClientMessage(Component.literal("\u00a7cThe worm spits you back out!"), false);
            worm.escapedGut();
            over = true;
        } else {
            player.displayClientMessage(
                    Component.literal("\u00a7eBurn the core: " + (LAND + TIME - t + 19) / 20 + "s"), true);
            if (t % 20 == 0) { // its heartbeat leads you to it
                level.playSound(null, core, SoundEvents.WARDEN_HEARTBEAT, SoundSource.HOSTILE, 2, 1);
            }
            if (t % 5 == 0) {
                level.sendParticles(ParticleTypes.HEART,
                        core.getX() + 0.5, core.getY() + 1.3, core.getZ() + 0.5, 1, 0.2, 0.2, 0.2, 0);
            }
        }
    }

    // Drop, stab, and drag the sword down the wall until you slow to a stop
    private void fall(ServerLevel level, ServerPlayer player) {
        if (seat == null || player.getVehicle() != seat) {
            lost = true;
            return;
        }
        double y = base.getY() + 26 - 0.6 * Math.min(t, STAB);
        if (t > STAB) {
            double p = (t - STAB) / (double) (LAND - STAB);
            y -= 13 * (1 - (1 - p) * (1 - p));
        }
        seat.setPos(seat.getX(), y, seat.getZ());
        if (t == STAB) stab(level, player);
        if (t >= STAB && y > base.getY() + 7) { // below this the sword stays stuck and you slide on
            if (blade != null) blade.setPos(base.getX() + 2.85, y + 1, base.getZ() + 0.5);
            level.sendParticles(ParticleTypes.DAMAGE_INDICATOR,
                    base.getX() + 2.85, y + 1, base.getZ() + 0.5, 3, 0.1, 0.3, 0.2, 0.05);
            if (t % 4 == 0) sound(player, SoundEvents.SLIME_BLOCK_BREAK, 0.7F);
        }
    }

    private void stab(ServerLevel level, ServerPlayer player) {
        var bag = player.getInventory();
        int slot = player.getMainHandItem().is(ItemTags.SWORDS) ? bag.selected : -1;
        for (int i = 0; slot < 0 && i < bag.getContainerSize(); i++) {
            if (bag.getItem(i).is(ItemTags.SWORDS)) slot = i;
        }
        if (slot >= 0) sword = bag.removeItem(slot, 1);
        player.swing(InteractionHand.MAIN_HAND, true);
        sound(player, SoundEvents.PLAYER_ATTACK_CRIT, 0.8F);
        // no sword in the bag: an iron one is only for show
        ItemStack shown = sword.isEmpty() ? new ItemStack(Items.IRON_SWORD) : sword;
        blade = EntityType.ITEM_DISPLAY.create(level);
        CompoundTag tag = new CompoundTag();
        tag.put("item", shown.save(level.registryAccess()));
        tag.putInt("teleport_duration", 2);
        blade.load(tag);
        blade.setPos(base.getX() + 2.85, seat.getY() + 1, base.getZ() + 0.5);
        blade.addTag(SWORD);
        level.addFreshEntity(blade);
    }

    private void ignite(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        sound(player, SoundEvents.FLINTANDSTEEL_USE, 1);
        sound(player, SoundEvents.BLAZE_SHOOT, 0.6F);
        if (!preview) sword = ItemStack.EMPTY; // it stays in the worm
        release(level, player);
        player.displayClientMessage(Component.literal("\u00a76The core is on fire!"), false);
        burn = 1;
        film(player, BURNING, BURN);
    }

    // Puts the player back, returns the sword if it is still owed, and takes the stomach away
    private void release(ServerLevel level, ServerPlayer player) {
        inside.remove(victim);
        film(player, EATEN, 0); // ends any shot still running
        dropSeat(player);
        player.teleportTo(level, back.x, back.y, back.z, player.getYRot(), 0);
        player.resetFallDistance();
        if (!sword.isEmpty() && !player.getInventory().add(sword)) player.drop(sword, false);
        sword = ItemStack.EMPTY;
        if (blade != null) blade.discard();
        clear(level);
    }

    private void dropSeat(ServerPlayer player) {
        if (seat == null) return;
        seat.removeTag(SEAT);
        player.stopRiding();
        seat.discard();
        seat = null;
    }

    private void burning(Sandworm worm, ServerLevel level) {
        burn++;
        worm.setRemainingFireTicks(40);
        worm.setPos(worm.getX(), worm.getY() - 0.12, worm.getZ()); // slumping into the ground
        level.sendParticles(ParticleTypes.FLAME, worm.getX(), worm.getY() + 8, worm.getZ(), 80, 2.5, 7, 2.5, 0.03);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, worm.getX(), worm.getY() + 10, worm.getZ(), 30, 3, 7, 3, 0.02);
        if (burn % 10 == 0) {
            level.playSound(null, worm.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 4, 0.6F);
        }
        if (burn >= BURN) {
            over = true;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(victim);
            if (!preview) worm.burnedToDeath(player); // a preview worm just vanishes
        }
    }

    private void build(ServerLevel level) {
        var random = level.getRandom();
        double angle = random.nextDouble() * Math.PI * 2;
        core = base.offset((int) Math.round(Math.cos(angle) * 8), 1, (int) Math.round(Math.sin(angle) * 8));
        for (int y = 0; y <= 31; y++) {
            for (int x = -10; x <= 10; x++) {
                for (int z = -10; z <= 10; z++) {
                    double d = Math.hypot(x, z);
                    boolean wall = y <= 6 ? d <= 10 && (y == 0 || y == 6 && d > 2 || d > 9)
                            : d <= 3.5 && (d > 2 || y == 31);
                    if (!wall) continue;
                    Block block = y == 0 ? Blocks.RED_MUSHROOM_BLOCK : Blocks.NETHER_WART_BLOCK;
                    if (y > 0 && random.nextInt(9) == 0) block = Blocks.OCHRE_FROGLIGHT; // just enough light
                    put(level, base.offset(x, y, z), block);
                }
            }
        }
        for (int i = 0; i < 28; i++) { // folds of flesh to search behind
            double a = random.nextDouble() * Math.PI * 2, d = 3 + random.nextDouble() * 5;
            BlockPos at = base.offset((int) (Math.cos(a) * d), 0, (int) (Math.sin(a) * d));
            if (at.distSqr(core) <= 6) continue;
            for (int y = 1, h = 1 + random.nextInt(5); y <= h; y++) {
                put(level, at.above(y), Blocks.NETHER_WART_BLOCK);
            }
        }
        put(level, core, Blocks.MAGMA_BLOCK);
    }

    private static void put(ServerLevel level, BlockPos at, Block block) {
        if (level.getBlockState(at).isAir() || block == Blocks.MAGMA_BLOCK) {
            level.setBlock(at, block.defaultBlockState(), 2 | 16);
        }
    }

    private void clear(ServerLevel level) {
        for (BlockPos at : BlockPos.betweenClosed(base.offset(-10, 0, -10), base.offset(10, 31, 10))) {
            var state = level.getBlockState(at);
            if (state.is(Blocks.NETHER_WART_BLOCK) || state.is(Blocks.RED_MUSHROOM_BLOCK)
                    || state.is(Blocks.OCHRE_FROGLIGHT) || state.is(Blocks.MAGMA_BLOCK)) {
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 2 | 16);
            }
        }
    }

    private static void sound(ServerPlayer player, SoundEvent sound, float pitch) {
        player.playNotifySound(sound, SoundSource.HOSTILE, 1, pitch);
    }

    CompoundTag save(ServerLevel level) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("victim", victim);
        tag.put("base", NbtUtils.writeBlockPos(base));
        tag.putDouble("x", back.x);
        tag.putDouble("y", back.y);
        tag.putDouble("z", back.z);
        tag.put("sword", sword.saveOptional(level.registryAccess()));
        tag.putInt("burn", burn);
        tag.putBoolean("preview", preview);
        return tag;
    }

    static WormGut load(ServerLevel level, CompoundTag tag) {
        WormGut gut = new WormGut();
        gut.victim = tag.getUUID("victim");
        gut.base = NbtUtils.readBlockPos(tag, "base").orElse(BlockPos.ZERO);
        gut.back = new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"));
        gut.sword = ItemStack.parseOptional(level.registryAccess(), tag.getCompound("sword"));
        gut.burn = tag.getInt("burn");
        gut.preview = tag.getBoolean("preview");
        gut.lost = true;
        return gut;
    }
}
