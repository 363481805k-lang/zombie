package com.example.zombieevolution;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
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
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

// The last act: the dying worm swallows its killer, who has to burn it from the inside
class WormGut {
    private static final String SEAT = "bloomGutSeat", SWORD = "bloomGutSword";
    private static final int STAB = 40, LAND = 170, TIME = 20 * 15, LIT = 100, BURN = 200, COLLAPSE = 100;
    private static final String REMAINS = "bloomRemains", LAND_AT = "bloomLand";
    private static final Map<UUID, WormGut> inside = new HashMap<>();
    static final int EATEN = 0, FALL = 1, BURNING = 2, CORE = 3; // the filmed parts
    private static final int GULP = 80;
    private static final String SCULPT = "bloomCore";
    private int lit; // ticks the core has been burning while you watch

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
        PacketDistributor.sendToPlayer(player, new Scene(kind, length, wormId, kind == CORE ? core : base));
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
            if (gut.t >= LAND && gut.lit == 0 && e.getEntity() instanceof ServerPlayer player
                    && Math.abs(e.getPos().getX() - gut.core.getX()) <= 1
                    && Math.abs(e.getPos().getZ() - gut.core.getZ()) <= 1
                    && e.getPos().getY() - gut.core.getY() <= 3) gut.ignite(player);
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
        if (lit > 0) {
            coreBurns(level, player);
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
                        core.getX() + 0.5, core.getY() + 3.5, core.getZ() + 0.5, 1, 0.2, 0.2, 0.2, 0);
            }
        }
    }

    // Drop, stab, and drag the sword down the wall until you slow to a stop
    private void fall(ServerLevel level, ServerPlayer player) {
        if (seat == null || player.getVehicle() != seat) {
            lost = true;
            return;
        }
        double y = base.getY() + 26 - 0.3 * Math.min(t, STAB);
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
        sound(player, SoundEvents.FLINTANDSTEEL_USE, 1);
        sound(player, SoundEvents.BLAZE_SHOOT, 0.6F);
        lit = 1;
        film(player, CORE, LIT);
    }

    // The fire climbs the stalks, the thing chars, and then you are thrown clear
    private void coreBurns(ServerLevel level, ServerPlayer player) {
        lit++;
        double grow = Math.min(1, lit / 60.0);
        level.sendParticles(ParticleTypes.FLAME, core.getX() + 0.5, core.getY() + 2, core.getZ() + 0.5,
                (int) (4 + 30 * grow), 1.8 * grow, 1.2 * grow, 1.8 * grow, 0.02);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, core.getX() + 0.5, core.getY() + 3.5, core.getZ() + 0.5,
                (int) (10 * grow), 1.5, 0.6, 1.5, 0.02);
        if (lit % 10 == 0) sound(player, SoundEvents.BLAZE_BURN, 0.6F);
        if (lit == 55) { // charred black
            for (Entity part : sculpture(level)) {
                if (!(part instanceof Display.BlockDisplay)) continue;
                CompoundTag tag = part.saveWithoutId(new CompoundTag());
                tag.put("block_state", NbtUtils.writeBlockState(Blocks.BLACKSTONE.defaultBlockState()));
                part.load(tag);
            }
            sound(player, SoundEvents.WARDEN_DEATH, 0.7F);
        }
        if (lit >= LIT) {
            if (!preview) sword = ItemStack.EMPTY; // it stays in the worm
            release(level, player);
            player.displayClientMessage(Component.literal("\u00a76The core is on fire!"), false);
            burn = 1;
            film(player, BURNING, BURN);
        }
    }

    private java.util.List<Entity> sculpture(ServerLevel level) {
        return level.getEntities((Entity) null, new net.minecraft.world.phys.AABB(core).inflate(4, 6, 4),
                e -> e.getTags().contains(SCULPT));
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
        if (burn == COLLAPSE) collapse(worm, level);
        drop(worm, level);
        if (burn < COLLAPSE) level.sendParticles(ParticleTypes.FLAME, worm.getX(), worm.getY() + 8, worm.getZ(), 80, 2.5, 7, 2.5, 0.03);
        if (burn < COLLAPSE) level.sendParticles(ParticleTypes.LARGE_SMOKE, worm.getX(), worm.getY() + 10, worm.getZ(), 30, 3, 7, 3, 0.02);
        if (burn % 10 == 0) {
            level.playSound(null, worm.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 4, 0.6F);
        }
        if (burn >= BURN) {
            over = true;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(victim);
            if (preview) remains(worm, level).forEach(Entity::discard); // nothing is left behind
            else worm.burnedToDeath(player);
        }
    }

    // The body comes apart: charred lengths of it, ribs showing, head first in a ring of teeth
    private void collapse(Sandworm worm, ServerLevel level) {
        worm.setInvisible(true);
        Vec3 away = worm.position().subtract(back).multiply(1, 0, 1);
        away = away.length() < 1 ? new Vec3(0, 0, 1) : away.normalize();
        Vec3 along = new Vec3(-away.z, 0, away.x); // lies side on to where you stand
        Quaternionf face = new Quaternionf().rotationY((float) Math.atan2(along.x, along.z));
        var random = level.getRandom();
        for (int i = 0; i < 12; i++) {
            float size = 4.2F - i * 0.25F;
            Vec3 spot = worm.position().add(along.scale((5 - i) * 2.4)).add(away.scale(Math.sin(i * 0.7) * 2.5));
            double ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    BlockPos.containing(spot)).getY() - 0.3;
            Vec3 high = new Vec3(spot.x, ground + 16 - i, spot.z);
            float lean = (random.nextFloat() - 0.5F) * 0.4F;
            Block[] char_ = {Blocks.COAL_BLOCK, Blocks.DRIED_KELP_BLOCK, Blocks.MOSS_BLOCK,
                    Blocks.MOSSY_COBBLESTONE, Blocks.BLACK_CONCRETE_POWDER, Blocks.MOSS_BLOCK};
            // a sagging core, heaped with clumps of charred moss
            chunk(level, high, ground, face, Blocks.DRIED_KELP_BLOCK,
                    0, size * 0.25F, 0, size * 0.8F, size * 0.5F, 2.4F, lean);
            for (int n = 0; n < 9; n++) {
                float lump = size * (0.2F + random.nextFloat() * 0.25F);
                chunk(level, high, ground, face, char_[random.nextInt(char_.length)],
                        (random.nextFloat() - 0.5F) * size * 0.8F,
                        size * (0.15F + random.nextFloat() * 0.4F),
                        (random.nextFloat() - 0.5F) * 2.4F,
                        lump, lump * 0.7F, lump, (random.nextFloat() - 0.5F) * 1.2F);
            }
            for (int n = 0; n < 7; n++) { // scraps and ash strewn over the sand around it
                float wide = 0.5F + random.nextFloat() * 1.1F;
                chunk(level, high, ground, face,
                        random.nextBoolean() ? Blocks.MOSS_BLOCK : Blocks.BLACK_CONCRETE_POWDER,
                        (random.nextFloat() - 0.5F) * 10, 0.33F + random.nextFloat() * 0.03F,
                        (random.nextFloat() - 0.5F) * 3, wide, 0.08F, wide, 0);
            }
            if (i % 2 == 1) { // ribs
                for (int way : new int[] {-1, 1}) {
                    chunk(level, high, ground, face, Blocks.BONE_BLOCK,
                            way * size * 0.5F, size * 0.6F, 0, 0.35F, size * 0.8F, 0.35F, way * 0.5F);
                }
            }
            if (i == 0) { // the open mouth
                for (int tooth = 0; tooth < 10; tooth++) {
                    double a = tooth * Math.PI / 5;
                    chunk(level, high, ground, face, Blocks.BONE_BLOCK,
                            (float) Math.cos(a) * size * 0.4F, size * 0.4F + (float) Math.sin(a) * size * 0.35F,
                            1.7F, 0.35F, 1.1F, 0.35F, (float) (a + Math.PI / 2));
                }
            }
        }
        level.playSound(null, worm.blockPosition(), SoundEvents.WARDEN_DEATH, SoundSource.HOSTILE, 4, 0.5F);
    }

    // x, y, z: where this piece sits compared with the ground under its length of body
    private void chunk(ServerLevel level, Vec3 high, double ground, Quaternionf face, Block block,
            float x, float y, float z, float w, float h, float d, float lean) {
        Entity piece = box(level, face, block, x, y, z, w, h, d, lean, 4);
        piece.setPos(high.x, high.y, high.z);
        piece.addTag(REMAINS);
        piece.getPersistentData().putDouble(LAND_AT, ground);
        level.addFreshEntity(piece);
    }

    private java.util.List<Entity> remains(Sandworm worm, ServerLevel level) {
        return level.getEntities((Entity) null, worm.getBoundingBox().inflate(40, 40, 40),
                e -> e.getTags().contains(REMAINS));
    }

    private void drop(Sandworm worm, ServerLevel level) {
        if (burn < COLLAPSE) return;
        var sand = new net.minecraft.core.particles.BlockParticleOption(
                ParticleTypes.BLOCK, Blocks.SAND.defaultBlockState());
        for (Entity piece : remains(worm, level)) {
            double land = piece.getPersistentData().getDouble(LAND_AT);
            if (piece.getY() > land) {
                double y = Math.max(land, piece.getY() - 0.07 * (burn - COLLAPSE));
                piece.setPos(piece.getX(), y, piece.getZ());
                if (y == land) {
                    level.sendParticles(sand, piece.getX(), land + 0.6, piece.getZ(), 30, 1.5, 0.3, 1.5, 0.3);
                    level.playSound(null, piece.blockPosition(), SoundEvents.SAND_BREAK, SoundSource.HOSTILE, 3, 0.5F);
                }
            } else if (level.getRandom().nextInt(40) == 0) { // still smouldering
                level.sendParticles(ParticleTypes.LARGE_SMOKE, piece.getX(), land + 2, piece.getZ(),
                        2, 0.6, 0.3, 0.6, 0.01);
            }
        }
    }

    private void build(ServerLevel level) {
        var random = level.getRandom();
        double angle = random.nextDouble() * Math.PI * 2;
        core = base.offset((int) Math.round(Math.cos(angle) * 6), 1, (int) Math.round(Math.sin(angle) * 6));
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
            if (at.distSqr(core) <= 20) continue;
            for (int y = 1, h = 1 + random.nextInt(5); y <= h; y++) {
                put(level, at.above(y), Blocks.NETHER_WART_BLOCK);
            }
        }
        for (int y = 0; y < 3; y++) put(level, core.above(y), Blocks.BARRIER); // what you click
        sculpt(level);
    }

    // The core: an insect on a pin, taken over by fungus, with three knobbed stalks bursting out of it
    private void sculpt(ServerLevel level) {
        Quaternionf face = new Quaternionf().rotationY((float) Math.atan2(
                base.getX() - core.getX(), base.getZ() - core.getZ())); // it looks at the middle
        var tan = Blocks.PACKED_MUD;
        var husk = Blocks.STRIPPED_JUNGLE_WOOD;
        var dark = Blocks.BLACKSTONE;
        part(level, face, Blocks.IRON_BLOCK, 0, 0.8F, 0, 0.14F, 1.6F, 0.14F, 0);
        part(level, face, tan, 0, 2.8F, 0, 1.6F, 1.6F, 1.2F, 0);
        part(level, face, tan, 0, 2.8F, 0, 1.35F, 1.35F, 1.3F, 0.785F);
        part(level, face, Blocks.BROWN_TERRACOTTA, 0, 2.95F, 0.67F, 0.32F, 1.45F, 0.08F, 0);
        part(level, face, dark, 0, 2.65F, 0.72F, 0.12F, 0.6F, 0.05F, 0);
        part(level, face, husk, 0, 1.85F, 0, 1.1F, 0.8F, 0.9F, 0);
        part(level, face, husk, -0.25F, 1.35F, 0.45F, 0.75F, 0.4F, 0.15F, 0.4F);
        part(level, face, Blocks.MOSS_BLOCK, 0, 3.65F, 0, 1.1F, 0.16F, 1, 0);
        for (int i = -3; i <= 3; i++) { // bristles
            part(level, face, dark, i * 0.17F, 3.95F, 0.2F, 0.03F, 0.5F, 0.03F, -i * 0.22F);
        }
        for (int way : new int[] {-1, 1}) { // folded legs
            part(level, face, dark, way * 0.5F, 2.05F, 0.75F, 0.16F, 1.0F, 0.16F, way * 0.1F);
            part(level, face, husk, way * 1.05F, 2.35F, 0.3F, 0.22F, 0.8F, 0.22F, way * 0.9F);
            part(level, face, dark, way * 1.3F, 1.75F, 0.3F, 0.18F, 1.1F, 0.18F, -way * 0.15F);
        }
        stalk(level, face, 0.7F, 2.9F, 2.5F, 3.7F, 0.34F, 1.15F);
        stalk(level, face, -0.7F, 2.9F, -2.8F, 4.2F, 0.3F, 0.75F);
        stalk(level, face, -0.6F, 3.3F, -1.5F, 4.1F, 0.24F, 0.65F);
    }

    private void stalk(ServerLevel level, Quaternionf face, float x, float y, float toX, float toY,
            float thick, float knob) {
        float dx = toX - x, dy = toY - y;
        part(level, face, Blocks.STRIPPED_BIRCH_WOOD, x + dx / 2, y + dy / 2, 0,
                thick, (float) Math.sqrt(dx * dx + dy * dy), thick, (float) Math.atan2(-dx, dy));
        part(level, face, Blocks.HONEYCOMB_BLOCK, toX, toY, 0, knob, knob, knob, 0);
        part(level, face, Blocks.HONEYCOMB_BLOCK, toX, toY, 0, knob * 0.85F, knob * 0.85F, knob * 1.1F, 0.785F);
        var random = level.getRandom();
        for (int i = 0; i < 12; i++) { // the warty surface
            Vector3f out = new Vector3f(random.nextFloat() - 0.5F, random.nextFloat() - 0.5F,
                    random.nextFloat() - 0.5F).normalize().mul(knob * 0.56F);
            float bump = knob * 0.14F;
            part(level, face, Blocks.YELLOW_TERRACOTTA, toX + out.x, toY + out.y, out.z, bump, bump, bump, 0);
        }
    }

    private void part(ServerLevel level, Quaternionf face, Block block, float x, float y, float z,
            float w, float h, float d, float lean) {
        Entity display = box(level, face, block, x, y, z, w, h, d, lean, 13);
        display.setPos(core.getX() + 0.5, core.getY(), core.getZ() + 0.5);
        display.addTag(SCULPT);
        level.addFreshEntity(display);
    }

    // One block-shaped piece: where its middle is, how big, and how far it leans
    private Entity box(ServerLevel level, Quaternionf face, Block block, float x, float y, float z,
            float w, float h, float d, float lean, int glow) {
        Quaternionf turn = new Quaternionf(face).rotateZ(lean);
        Vector3f corner = turn.transform(new Vector3f(w, h, d).mul(0.5F));
        Vector3f move = face.transform(new Vector3f(x, y, z)).sub(corner);
        CompoundTag shape = new CompoundTag();
        shape.put("translation", floats(move.x, move.y, move.z));
        shape.put("left_rotation", floats(turn.x, turn.y, turn.z, turn.w));
        shape.put("scale", floats(w, h, d));
        shape.put("right_rotation", floats(0, 0, 0, 1));
        CompoundTag light = new CompoundTag();
        light.putInt("sky", 13); // lit well enough to see inside the worm
        light.putInt("block", glow);
        CompoundTag tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(block.defaultBlockState()));
        tag.put("transformation", shape);
        if (glow > 4) tag.put("brightness", light); // remains out on the sand use the daylight
        tag.putInt("teleport_duration", 2);
        tag.putFloat("view_range", 3);
        Entity display = EntityType.BLOCK_DISPLAY.create(level);
        display.load(tag);
        return display;
    }

    private static ListTag floats(float... values) {
        ListTag list = new ListTag();
        for (float value : values) list.add(FloatTag.valueOf(value));
        return list;
    }

    private static void put(ServerLevel level, BlockPos at, Block block) {
        if (level.getBlockState(at).isAir() || block == Blocks.BARRIER) {
            level.setBlock(at, block.defaultBlockState(), 2 | 16);
        }
    }

    private void clear(ServerLevel level) {
        if (core != null) sculpture(level).forEach(Entity::discard);
        for (BlockPos at : BlockPos.betweenClosed(base.offset(-10, 0, -10), base.offset(10, 31, 10))) {
            var state = level.getBlockState(at);
            if (state.is(Blocks.NETHER_WART_BLOCK) || state.is(Blocks.RED_MUSHROOM_BLOCK)
                    || state.is(Blocks.OCHRE_FROGLIGHT) || state.is(Blocks.BARRIER)) {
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
        tag.put("core", NbtUtils.writeBlockPos(core));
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
        gut.core = NbtUtils.readBlockPos(tag, "core").orElse(gut.base);
        gut.preview = tag.getBoolean("preview");
        gut.lost = true;
        return gut;
    }
}
