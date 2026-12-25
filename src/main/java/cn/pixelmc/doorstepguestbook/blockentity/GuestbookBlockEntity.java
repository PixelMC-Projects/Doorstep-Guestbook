package cn.pixelmc.doorstepguestbook.blockentity;

import cn.pixelmc.doorstepguestbook.block.AbstractGuestbookBlock;
import cn.pixelmc.doorstepguestbook.config.GuestbookServerConfig;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkServerRuntime;
import cn.pixelmc.doorstepguestbook.model.GuestbookData;
import cn.pixelmc.doorstepguestbook.model.GuestbookEntry;
import cn.pixelmc.doorstepguestbook.model.GuestbookRules;
import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;
import cn.pixelmc.doorstepguestbook.network.ModNetwork;
import cn.pixelmc.doorstepguestbook.network.S2CGuestbookFeedbackPacket;
import cn.pixelmc.doorstepguestbook.network.S2COpenGuestbookPacket;
import cn.pixelmc.doorstepguestbook.registry.ModBlockEntities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

public final class GuestbookBlockEntity extends BlockEntity {
    private static final String TAG_ACTIVE_VIEWERS = "ActiveViewers";
    private static final String TAG_WRITE_ANIM_TICKS = "WriteAnimTicks";
    private static final String TAG_PAGE_FLIP_TICKS = "PageFlipTicks";

    private GuestbookData data = new GuestbookData();

    // Server-side transient state (not saved to NBT)
    private final Set<UUID> activeViewerUuids = new HashSet<>();
    private final Map<UUID, Long> lastSubmitByPlayer = new HashMap<>();
    private int serverWriteAnimTicks;
    private int serverPageFlipTicks;

    // Client-side animation state (synced & smoothly interpolated every tick)
    private int syncedViewerCount;
    private int clientWriteTicks;
    private int clientPageFlipTicks;
    private float openProgress;
    private float prevOpenProgress;
    private float writeProgress;
    private float prevWriteProgress;
    private float flipProgress;
    private float prevFlipProgress;
    private int clientTickAge;

    public GuestbookBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.GUESTBOOK.get(), pos, state);
    }

    public GuestbookData getData() {
        return data;
    }

    public GuestbookStyle getStyle() {
        if (getBlockState().getBlock() instanceof AbstractGuestbookBlock block) {
            return block.getStyle();
        }
        return GuestbookStyle.TABLETOP;
    }

    public GuestbookWood getWood() {
        if (getBlockState().getBlock() instanceof AbstractGuestbookBlock block) {
            return block.getWood();
        }
        return GuestbookWood.OAK;
    }

    public Direction getFacing() {
        if (getBlockState().hasProperty(AbstractGuestbookBlock.FACING)) {
            return getBlockState().getValue(AbstractGuestbookBlock.FACING);
        }
        return Direction.NORTH;
    }

    public void initializeOwnerIfUnset(Player placer) {
        if (data.getOwnerUuid() == null) {
            data.setOwner(placer.getUUID(), placer.getGameProfile().getName());
            setChanged();
            syncToClients();
        }
        if (level instanceof ServerLevel serverLevel) {
            ensureDeskId(serverLevel);
        }
    }

    /**
     * Ensures this block entity has a unique deskId registered in the world ledger. Never reverts
     * photos already committed to the ledger while this chunk was unloaded.
     */
    public UUID ensureDeskId(ServerLevel serverLevel) {
        UUID previous = data.getDeskId();
        UUID resolved =
                LandmarkServerRuntime.current()
                        .map(
                                rt ->
                                        rt.syncLiveDesk(
                                                serverLevel,
                                                worldPosition,
                                                previous,
                                                data.getOwnerUuid()))
                        .orElseGet(() -> previous != null ? previous : UUID.randomUUID());
        if (!resolved.equals(previous)) {
            data.setDeskId(resolved);
            setChanged();
        }
        return resolved;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) {
            ensureDeskId(serverLevel);
        }
    }

    public void openForPlayer(ServerPlayer player) {
        if (level instanceof ServerLevel serverLevel) {
            ensureDeskId(serverLevel);
        }
        boolean isOwnerOrAdmin = isOwnerOrAdmin(player);
        boolean unreadCleared = false;
        if (isOwnerOrAdmin && data.getUnreadCount() > 0) {
            data.markAllRead();
            unreadCleared = true;
            setChanged();
        }
        activeViewerUuids.add(player.getUUID());
        serverPageFlipTicks = Math.max(serverPageFlipTicks, 18);
        if (level != null) {
            level.playSound(
                    null,
                    worldPosition,
                    SoundEvents.BOOK_PAGE_TURN,
                    SoundSource.BLOCKS,
                    0.7F,
                    0.95F + level.random.nextFloat() * 0.1F);
        }
        if (unreadCleared || activeViewerUuids.size() == 1 || serverPageFlipTicks > 0) {
            syncToClients();
        }
        sendOpenPacket(player);
    }

    public void closeForPlayer(ServerPlayer player) {
        if (activeViewerUuids.remove(player.getUUID())) {
            syncToClients();
        }
    }

    public void handleAddEntry(ServerPlayer player, String rawMessage, GuestbookStamp stamp) {
        boolean isOwnerOrAdmin = isOwnerOrAdmin(player);
        if (!data.isAcceptingMessages() && !isOwnerOrAdmin) {
            sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.CLOSED, "");
            return;
        }
        long now = System.currentTimeMillis();
        int cooldownSec = GuestbookServerConfig.SUBMIT_COOLDOWN_SECONDS.get();
        if (!isOwnerOrAdmin) {
            long last = lastSubmitByPlayer.getOrDefault(player.getUUID(), 0L);
            long remaining = GuestbookRules.remainingCooldownMs(last, now, cooldownSec);
            if (remaining > 0L) {
                long sec = (remaining + 999L) / 1000L;
                sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.COOLDOWN, Long.toString(sec));
                return;
            }
        }
        int maxLen = GuestbookServerConfig.MAX_MESSAGE_LENGTH.get();
        int maxEntries = GuestbookServerConfig.MAX_ENTRIES.get();
        Optional<GuestbookEntry> added =
                data.addEntry(
                        player.getUUID(),
                        player.getGameProfile().getName(),
                        rawMessage,
                        stamp,
                        now,
                        maxLen,
                        maxEntries);
        if (added.isEmpty()) {
            sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.EMPTY_OR_FULL, "");
            return;
        }
        lastSubmitByPlayer.put(player.getUUID(), now);
        serverWriteAnimTicks = 44;
        serverPageFlipTicks = 20;
        setChanged();
        syncToClients();

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.playSound(
                    null,
                    worldPosition,
                    SoundEvents.VILLAGER_WORK_CARTOGRAPHER,
                    SoundSource.BLOCKS,
                    0.75F,
                    1.15F);
            if (stamp != null && stamp != GuestbookStamp.NONE) {
                serverLevel.playSound(
                        null, worldPosition, SoundEvents.BOOK_PUT, SoundSource.BLOCKS, 0.85F, 1.1F);
            }
            if (GuestbookServerConfig.ENABLE_WORLD_PARTICLES.get()) {
                double cx = worldPosition.getX() + 0.5;
                double cy = worldPosition.getY() + particleBaseY();
                double cz = worldPosition.getZ() + 0.5;
                serverLevel.sendParticles(
                        ParticleTypes.ENCHANT, cx, cy + 0.15, cz, 8, 0.22, 0.12, 0.22, 0.02);
                serverLevel.sendParticles(
                        ParticleTypes.SQUID_INK, cx, cy, cz, 4, 0.12, 0.06, 0.12, 0.01);
            }
        }
        sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.ENTRY_ADDED, "");
        broadcastSnapshotToViewers();
        LandmarkServerRuntime.current().ifPresent(rt -> rt.syncDeskComments(this));
    }

    public void handleUpdateOwnerSettings(
            ServerPlayer player, String rawTitle, String rawWelcome, boolean accepting) {
        if (!isOwnerOrAdmin(player)) {
            sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.NO_PERMISSION, "");
            return;
        }
        data.setTitle(rawTitle);
        data.setWelcomeMessage(rawWelcome, GuestbookServerConfig.MAX_WELCOME_LENGTH.get());
        data.setAcceptingMessages(accepting);
        setChanged();
        syncToClients();
        if (level != null) {
            level.playSound(
                    null,
                    worldPosition,
                    SoundEvents.BOOK_PAGE_TURN,
                    SoundSource.BLOCKS,
                    0.65F,
                    1.05F);
        }
        sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.SETTINGS_SAVED, "");
        broadcastSnapshotToViewers();
    }

    public void handleManageEntry(ServerPlayer player, UUID entryId, EntryAction action) {
        Optional<GuestbookEntry> found = data.findEntry(entryId);
        if (found.isEmpty()) {
            return;
        }
        boolean ownerOrAdmin = isOwnerOrAdmin(player);
        GuestbookEntry entry = found.get();

        switch (action) {
            case PIN -> {
                if (!ownerOrAdmin) {
                    sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.NO_PERMISSION, "");
                    return;
                }
                data.togglePin(entryId);
            }
            case THANK -> {
                if (!ownerOrAdmin) {
                    sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.NO_PERMISSION, "");
                    return;
                }
                data.toggleThank(entryId, System.currentTimeMillis());
                if (level instanceof ServerLevel serverLevel) {
                    serverLevel.playSound(
                            null,
                            worldPosition,
                            SoundEvents.BOOK_PUT,
                            SoundSource.BLOCKS,
                            0.75F,
                            1.25F);
                    if (GuestbookServerConfig.ENABLE_WORLD_PARTICLES.get() && entry.isThanked()) {
                        serverLevel.sendParticles(
                                ParticleTypes.HEART,
                                worldPosition.getX() + 0.5,
                                worldPosition.getY() + particleBaseY() + 0.15,
                                worldPosition.getZ() + 0.5,
                                3,
                                0.18,
                                0.1,
                                0.18,
                                0.01);
                    }
                }
            }
            case DELETE -> {
                boolean canDelete =
                        GuestbookRules.canDeleteEntry(
                                player.getUUID(),
                                player.hasPermissions(2),
                                data.getOwnerUuid(),
                                entry.getAuthorUuid(),
                                GuestbookServerConfig.ALLOW_VISITOR_DELETE_OWN.get());
                if (!canDelete) {
                    sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.NO_PERMISSION, "");
                    return;
                }
                data.deleteEntry(entryId);
            }
        }
        setChanged();
        syncToClients();
        sendFeedback(player, S2CGuestbookFeedbackPacket.Kind.UPDATED, "");
        broadcastSnapshotToViewers();
        if (action == EntryAction.DELETE) {
            LandmarkServerRuntime.current().ifPresent(rt -> rt.syncDeskComments(this));
        }
    }

    private void broadcastSnapshotToViewers() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        Iterator<UUID> it = activeViewerUuids.iterator();
        while (it.hasNext()) {
            UUID uuid = it.next();
            ServerPlayer viewer = serverLevel.getServer().getPlayerList().getPlayer(uuid);
            if (viewer == null || viewer.distanceToSqr(worldPosition.getCenter()) > 100.0) {
                it.remove();
            } else {
                sendOpenPacket(viewer);
            }
        }
    }

    private void sendOpenPacket(ServerPlayer player) {
        long now = System.currentTimeMillis();
        int cooldownSec = GuestbookServerConfig.SUBMIT_COOLDOWN_SECONDS.get();
        long remainingMs =
                isOwnerOrAdmin(player)
                        ? 0L
                        : GuestbookRules.remainingCooldownMs(
                                lastSubmitByPlayer.getOrDefault(player.getUUID(), 0L),
                                now,
                                cooldownSec);
        ModNetwork.sendToPlayer(
                player,
                new S2COpenGuestbookPacket(
                        worldPosition,
                        getStyle(),
                        getWood(),
                        data.toTag(),
                        isOwnerOrAdmin(player),
                        GuestbookServerConfig.ALLOW_VISITOR_DELETE_OWN.get(),
                        GuestbookServerConfig.MAX_MESSAGE_LENGTH.get(),
                        GuestbookServerConfig.MAX_WELCOME_LENGTH.get(),
                        (int) ((remainingMs + 999L) / 1000L)));
    }

    private void sendFeedback(
            ServerPlayer player, S2CGuestbookFeedbackPacket.Kind kind, String detail) {
        ModNetwork.sendToPlayer(
                player, new S2CGuestbookFeedbackPacket(worldPosition, kind, detail));
    }

    public boolean isOwnerOrAdmin(ServerPlayer player) {
        return GuestbookRules.isOwnerOrAdmin(
                player.getUUID(), player.hasPermissions(2), data.getOwnerUuid());
    }

    private double particleBaseY() {
        return switch (getStyle()) {
            case TABLETOP -> 0.28;
            case PEDESTAL -> 0.96;
            case WALL -> 0.65;
        };
    }

    public static void serverTick(
            Level level, BlockPos pos, BlockState state, GuestbookBlockEntity be) {
        boolean changed = false;
        if (be.serverWriteAnimTicks > 0) {
            be.serverWriteAnimTicks--;
            if (be.serverWriteAnimTicks == 0) {
                changed = true;
            }
        }
        if (be.serverPageFlipTicks > 0) {
            be.serverPageFlipTicks--;
            if (be.serverPageFlipTicks == 0) {
                changed = true;
            }
        }
        if ((level.getGameTime() % 40L) == 0L && !be.activeViewerUuids.isEmpty()) {
            if (level instanceof ServerLevel serverLevel) {
                int before = be.activeViewerUuids.size();
                be.activeViewerUuids.removeIf(
                        uuid -> {
                            ServerPlayer p =
                                    serverLevel.getServer().getPlayerList().getPlayer(uuid);
                            return p == null || p.distanceToSqr(pos.getCenter()) > 100.0;
                        });
                if (be.activeViewerUuids.size() != before) {
                    changed = true;
                }
            }
        }
        if (changed) {
            be.syncToClients();
        }
    }

    public static void clientTick(
            Level level, BlockPos pos, BlockState state, GuestbookBlockEntity be) {
        be.clientTickAge++;
        be.prevOpenProgress = be.openProgress;
        be.prevWriteProgress = be.writeProgress;
        be.prevFlipProgress = be.flipProgress;

        float targetOpen = be.syncedViewerCount > 0 ? 1.0F : 0.0F;
        be.openProgress += (targetOpen - be.openProgress) * 0.18F;
        if (Math.abs(targetOpen - be.openProgress) < 0.005F) {
            be.openProgress = targetOpen;
        }

        if (be.clientWriteTicks > 0) {
            be.clientWriteTicks--;
            be.writeProgress = Mth.clamp(be.writeProgress + 0.12F, 0.0F, 1.0F);
        } else {
            be.writeProgress = Mth.clamp(be.writeProgress - 0.09F, 0.0F, 1.0F);
        }

        if (be.clientPageFlipTicks > 0) {
            be.clientPageFlipTicks--;
            be.flipProgress = 1.0F - (be.clientPageFlipTicks / 20.0F);
        } else {
            be.flipProgress = 0.0F;
        }

        // Gentle unread sparkle hint for nearby owner when unread messages exist
        if (be.data.getUnreadCount() > 0 && (be.clientTickAge % 28) == 0) {
            Player nearest =
                    level.getNearestPlayer(
                            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 10.0, false);
            if (nearest != null
                    && be.data.getOwnerUuid() != null
                    && be.data.getOwnerUuid().equals(nearest.getUUID())) {
                double cx = pos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 0.28;
                double cy = pos.getY() + be.particleBaseY() + 0.08;
                double cz = pos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 0.28;
                level.addParticle(ParticleTypes.WAX_ON, cx, cy, cz, 0.0, 0.02, 0.0);
            }
        }
    }

    public float getOpenProgress(float partialTick) {
        return Mth.lerp(partialTick, prevOpenProgress, openProgress);
    }

    public float getWriteProgress(float partialTick) {
        return Mth.lerp(partialTick, prevWriteProgress, writeProgress);
    }

    public float getFlipProgress(float partialTick) {
        return Mth.lerp(partialTick, prevFlipProgress, flipProgress);
    }

    public int getClientTickAge() {
        return clientTickAge;
    }

    public boolean hasUnread() {
        return data.getUnreadCount() > 0;
    }

    private void syncToClients() {
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(
                    worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put(GuestbookData.ROOT_TAG, data.toTag());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains(GuestbookData.ROOT_TAG)) {
            this.data = GuestbookData.fromTag(tag.getCompound(GuestbookData.ROOT_TAG));
        }
        if (tag.contains(TAG_ACTIVE_VIEWERS)) {
            this.syncedViewerCount = tag.getInt(TAG_ACTIVE_VIEWERS);
        }
        if (tag.contains(TAG_WRITE_ANIM_TICKS)) {
            int syncedWrite = tag.getInt(TAG_WRITE_ANIM_TICKS);
            if (syncedWrite > this.clientWriteTicks) {
                this.clientWriteTicks = syncedWrite;
            }
        }
        if (tag.contains(TAG_PAGE_FLIP_TICKS)) {
            int syncedFlip = tag.getInt(TAG_PAGE_FLIP_TICKS);
            if (syncedFlip > this.clientPageFlipTicks) {
                this.clientPageFlipTicks = syncedFlip;
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = super.getUpdateTag();
        tag.put(GuestbookData.ROOT_TAG, data.toTag());
        tag.putInt(TAG_ACTIVE_VIEWERS, activeViewerUuids.size());
        tag.putInt(TAG_WRITE_ANIM_TICKS, serverWriteAnimTicks);
        tag.putInt(TAG_PAGE_FLIP_TICKS, serverPageFlipTicks);
        return tag;
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public enum EntryAction {
        PIN,
        THANK,
        DELETE
    }
}
