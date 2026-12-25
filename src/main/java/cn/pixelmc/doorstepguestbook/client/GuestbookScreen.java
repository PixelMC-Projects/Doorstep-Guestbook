package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkClientPhotos;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkDeskThumbnail;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkOwnerSession;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkNetwork;
import cn.pixelmc.doorstepguestbook.model.GuestbookData;
import cn.pixelmc.doorstepguestbook.model.GuestbookEntry;
import cn.pixelmc.doorstepguestbook.model.GuestbookRules;
import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;
import cn.pixelmc.doorstepguestbook.network.C2SAddEntryPacket;
import cn.pixelmc.doorstepguestbook.network.C2SCloseGuestbookPacket;
import cn.pixelmc.doorstepguestbook.network.C2SManageEntryPacket;
import cn.pixelmc.doorstepguestbook.network.C2SUpdateOwnerSettingsPacket;
import cn.pixelmc.doorstepguestbook.network.ModNetwork;
import cn.pixelmc.doorstepguestbook.network.S2CGuestbookFeedbackPacket;
import cn.pixelmc.doorstepguestbook.network.S2COpenGuestbookPacket;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import org.lwjgl.glfw.GLFW;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Handcrafted parchment hardcover guestbook screen featuring 6 wood-matched leather covers, 2x
 * supersampled pixel-art atlas chrome, integrated paper-ruled text inputs, bookmark tabs, sculpted
 * wax seals, spring-damped stamp micro-animations, and full GUI Scale 1x–4x auto-fit scaling.
 */
public final class GuestbookScreen extends Screen {
    private static final int BOOK_W = GuestbookUiAtlas.BOOK_W;
    private static final int BOOK_H = GuestbookUiAtlas.BOOK_H;
    private static final int PAGE_W = 148;
    private static final int LEFT_PAGE_OFFSET_X = 24;
    private static final int RIGHT_PAGE_OFFSET_X = 196;
    private static final int ENVELOPE_W = 392;
    private static final int ENVELOPE_H = 268;
    private static final int ENTRIES_PER_PAGE = 2;
    private static final int ENTRIES_PER_SPREAD = 4;

    private static final long OPEN_ANIM_MS = 220L;
    private static final long PAGE_TURN_ANIM_MS = 200L;
    private static final long STAMP_SPRING_MS = 280L;
    private static final long SCROLL_TURN_DEBOUNCE_MS = 140L;
    private static final long TOAST_DURATION_MS = 3000L;

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final BlockPos blockPos;
    private final GuestbookStyle style;
    private final GuestbookWood wood;
    private GuestbookData data;
    private boolean ownerOrAdmin;
    private boolean allowVisitorDeleteOwn;
    private int maxMessageLength;
    private int maxWelcomeLength;
    private long cooldownEndsAtMs;

    // Navigation & editor state
    private int spreadIndex = 0; // 0 = Cover & Composer; 1..N = Entry spreads
    private boolean editingOwnerSettings = false;
    private boolean viewingLandmarkTab = false;
    private boolean confirmWithdrawPending = false;
    private static final ResourceLocation LANDMARK_THUMB_TEX_ID =
            ResourceLocation.fromNamespaceAndPath(
                    "doorstepguestbook", "dynamic/landmark_desk_thumb");
    private static final String[] LANDMARK_STAMP_LABELS = {"雪驿", "樱桥", "海灯", "麦田", "萤林", "星轨"};
    private static final int[] LANDMARK_STAMP_SKY = {
        0xFF2B4358, 0xFF7B4C61, 0xFF284F6B, 0xFF8C5D34, 0xFF2E5742, 0xFF332D54
    };
    private static final int[] LANDMARK_STAMP_GROUND = {
        0xFFE4ECF2, 0xFFF2C8D4, 0xFFD9C39A, 0xFFE2B963, 0xFF6B9E68, 0xFF9C8CE0
    };

    private boolean landmarkIncludePhoto = true;
    private String landmarkStamp = "snow";
    private DynamicTexture landmarkThumbTex;
    private String loadedPreviewSha = "";
    private String requestedPreviewSha = "";
    private String failedPreviewSha = "";
    private long previewGeneration;
    private boolean editAcceptingFlag = true;
    private GuestbookStamp selectedStamp = GuestbookStamp.HEART;
    private final LandmarkGuideState landmarkGuide =
            new LandmarkGuideState(LandmarkGuideState.TOPIC_GUESTBOOK);

    // Micro-animation state
    private final long openedAtMs = Util.getMillis();
    private long pageTurnAtMs = 0L;
    private int pageTurnDir = 1;
    private long lastScrollTurnMs = 0L;
    private long submitBounceAtMs = 0L;
    private long stampPickBounceAtMs = 0L;
    private UUID thankedBounceEntryId;
    private long thankedBounceAtMs = 0L;

    // Toast feedback banner
    private Component feedbackText;
    private boolean feedbackError = false;
    private int feedbackColor = GuestbookUiAtlas.INK_TOAST_SUCCESS;
    private long feedbackShownAtMs = 0L;
    private long feedbackUntilMs = 0L;

    // Custom parchment text fields (zero vanilla black boxes)
    private ParchmentTextField noteField;
    private ParchmentTextField ownerTitleField;
    private ParchmentTextField ownerWelcomeField;
    private ParchmentTextField landmarkTitleField;
    private ParchmentTextField landmarkMessageField;
    private ParchmentTextField landmarkSignField;

    // Interactive click zones & press tracking
    private final List<ClickZone> clickZones = new ArrayList<>();
    private String pressedZoneId = null;

    // Cached layout & adaptive scale transform
    private int bookLeft;
    private int bookTop;
    private float uiScale = 1.0F;
    private float lastRenderScale = 1.0F;
    private float lastSlideY = 0.0F;

    public GuestbookScreen(S2COpenGuestbookPacket packet) {
        super(Component.translatable("gui.doorstepguestbook.default_title"));
        this.blockPos = packet.pos();
        this.style = packet.style();
        this.wood = packet.wood();
        applyPacketState(packet);
        LandmarkOwnerSession.beginDesk(blockPos, data.getDeskId());
    }

    public boolean acceptsLandmark(UUID desk) {
        return desk != null && (data.getDeskId() == null || data.getDeskId().equals(desk));
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    private void applyPacketState(S2COpenGuestbookPacket packet) {
        this.data = GuestbookData.fromTag(packet.dataTag());
        this.ownerOrAdmin = packet.ownerOrAdmin();
        this.allowVisitorDeleteOwn = packet.allowVisitorDeleteOwn();
        this.maxMessageLength = Math.max(20, packet.maxMessageLength());
        this.maxWelcomeLength = Math.max(20, packet.maxWelcomeLength());
        int cdSec = Math.max(0, packet.cooldownSecondsRemaining());
        this.cooldownEndsAtMs = cdSec > 0 ? Util.getMillis() + cdSec * 1000L : 0L;
        int totalSpreads = getTotalSpreads();
        if (this.spreadIndex >= totalSpreads) {
            this.spreadIndex = Math.max(0, totalSpreads - 1);
        }
    }

    public void applyServerUpdate(S2COpenGuestbookPacket packet) {
        applyPacketState(packet);
        if (!ownerOrAdmin && viewingLandmarkTab) leaveLandmark();
        rebuildWidgets();
    }

    public void onLandmarkStateUpdated(LandmarkNetwork.S2CLandmarkDeskStatePacket pkt) {
        if (pkt == null) {
            return;
        }
        if (!pkt.landmarkAvailable() && viewingLandmarkTab) {
            leaveLandmark();
            rebuildWidgets();
        }
        if (pkt.feedbackMessage() != null && !pkt.feedbackMessage().isBlank()) {
            long now = Util.getMillis();
            this.feedbackError = pkt.feedbackError();
            this.feedbackColor =
                    pkt.feedbackError()
                            ? GuestbookUiAtlas.INK_TOAST_ERROR
                            : GuestbookUiAtlas.INK_TOAST_SUCCESS;
            this.feedbackShownAtMs = now;
            this.feedbackUntilMs = now + TOAST_DURATION_MS;
            this.feedbackText = Component.literal(pkt.feedbackMessage());
            if (!pkt.feedbackError()) {
                LandmarkOwnerSession.markDraftClean(blockPos);
                confirmWithdrawPending = false;
                playUiSound(SoundEvents.BOOK_PUT, 1.1F);
            }
        }
        syncLandmarkFieldsFromSession(false);
        if (viewingLandmarkTab) {
            if (pkt.readOnly() || !pkt.registered()) confirmWithdrawPending = false;
            rebuildWidgets();
            ensureLandmarkPhotoPreviewLoaded();
        }
    }

    public void showFeedback(S2CGuestbookFeedbackPacket.Kind kind, String detail) {
        boolean isError =
                kind == S2CGuestbookFeedbackPacket.Kind.CLOSED
                        || kind == S2CGuestbookFeedbackPacket.Kind.COOLDOWN
                        || kind == S2CGuestbookFeedbackPacket.Kind.EMPTY_OR_FULL
                        || kind == S2CGuestbookFeedbackPacket.Kind.NO_PERMISSION;
        long now = Util.getMillis();
        this.feedbackError = isError;
        this.feedbackColor =
                isError ? GuestbookUiAtlas.INK_TOAST_ERROR : GuestbookUiAtlas.INK_TOAST_SUCCESS;
        this.feedbackShownAtMs = now;
        this.feedbackUntilMs = now + TOAST_DURATION_MS;
        this.feedbackText =
                switch (kind) {
                    case ENTRY_ADDED -> {
                        if (noteField != null) {
                            noteField.setValue("");
                        }
                        submitBounceAtMs = now;
                        playUiSound(SoundEvents.BOOK_PUT, 1.15F);
                        yield Component.translatable("gui.doorstepguestbook.feedback.entry_added");
                    }
                    case SETTINGS_SAVED -> {
                        editingOwnerSettings = false;
                        rebuildWidgets();
                        yield Component.translatable(
                                "gui.doorstepguestbook.feedback.settings_saved");
                    }
                    case UPDATED ->
                            Component.translatable("gui.doorstepguestbook.feedback.updated");
                    case CLOSED -> Component.translatable("gui.doorstepguestbook.feedback.closed");
                    case COOLDOWN ->
                            Component.translatable(
                                    "gui.doorstepguestbook.feedback.cooldown", detail);
                    case EMPTY_OR_FULL ->
                            Component.translatable("gui.doorstepguestbook.feedback.empty_or_full");
                    case NO_PERMISSION ->
                            Component.translatable("gui.doorstepguestbook.feedback.no_permission");
                };
    }

    private int getTotalSpreads() {
        int entryCount = data.getEntries().size();
        int entrySpreads = Math.max(1, (entryCount + ENTRIES_PER_SPREAD - 1) / ENTRIES_PER_SPREAD);
        return 1 + entrySpreads;
    }

    private int getCooldownRemainingSec() {
        if (ownerOrAdmin || cooldownEndsAtMs <= 0L) {
            return 0;
        }
        long remainingMs = cooldownEndsAtMs - Util.getMillis();
        if (remainingMs <= 0L) {
            return 0;
        }
        return (int) ((remainingMs + 999L) / 1000L);
    }

    @Override
    protected void init() {
        computeLayoutMetrics();
        if (ownerOrAdmin && LandmarkCameraClientBridge.isChannelNegotiated()) {
            LandmarkCameraClientBridge.requestDeskLandmarkState(blockPos);
        }
        syncLandmarkFieldsFromSession(false);
        rebuildWidgets();
    }

    private void computeLayoutMetrics() {
        if (this.width < ENVELOPE_W || this.height < ENVELOPE_H) {
            float sx = (this.width - 8.0F) / ENVELOPE_W;
            float sy = (this.height - 8.0F) / ENVELOPE_H;
            this.uiScale = Mth.clamp(Math.min(sx, sy), 0.50F, 1.0F);
        } else {
            this.uiScale = 1.0F;
        }
        this.bookLeft = (this.width - BOOK_W) / 2;
        this.bookTop = (this.height - BOOK_H) / 2 + 2;
    }

    @Override
    protected void rebuildWidgets() {
        if (viewingLandmarkTab && !landmarkOpen()) leaveLandmark();
        String savedNote = noteField != null ? noteField.getValue() : "";
        String savedTitle = ownerTitleField != null ? ownerTitleField.getValue() : data.getTitle();
        String savedWelcome =
                ownerWelcomeField != null ? ownerWelcomeField.getValue() : data.getWelcomeMessage();
        var lmDraft = LandmarkOwnerSession.draftFor(blockPos).orElse(null);
        String savedLmTitle =
                landmarkTitleField != null
                        ? landmarkTitleField.getValue()
                        : (lmDraft != null && (lmDraft.dirty || !lmDraft.title.isEmpty())
                                ? lmDraft.title
                                : data.getTitle());
        String savedLmMessage =
                landmarkMessageField != null
                        ? landmarkMessageField.getValue()
                        : (lmDraft != null && (lmDraft.dirty || !lmDraft.message.isEmpty())
                                ? lmDraft.message
                                : data.getWelcomeMessage());
        String savedLmSign =
                landmarkSignField != null
                        ? landmarkSignField.getValue()
                        : (lmDraft != null ? lmDraft.sign : "");
        boolean noteWasFocused = noteField != null && noteField.isFocused();
        boolean titleWasFocused = ownerTitleField != null && ownerTitleField.isFocused();
        boolean welcomeWasFocused = ownerWelcomeField != null && ownerWelcomeField.isFocused();
        boolean lmTitleWasFocused = landmarkTitleField != null && landmarkTitleField.isFocused();
        boolean lmMsgWasFocused = landmarkMessageField != null && landmarkMessageField.isFocused();
        boolean lmSignWasFocused = landmarkSignField != null && landmarkSignField.isFocused();

        clearWidgets();
        noteField = null;
        ownerTitleField = null;
        ownerWelcomeField = null;
        landmarkTitleField = null;
        landmarkMessageField = null;
        landmarkSignField = null;

        int leftX = bookLeft + LEFT_PAGE_OFFSET_X;
        int rightX = bookLeft + RIGHT_PAGE_OFFSET_X;

        if (viewingLandmarkTab
                && ownerOrAdmin
                && LandmarkOwnerSession.isLandmarkTabVisible(blockPos)) {
            landmarkTitleField =
                    new ParchmentTextField(
                            this.font,
                            leftX,
                            bookTop + 56,
                            PAGE_W,
                            18,
                            true,
                            Component.literal("如：北坡雪驿、樱桥茶寮"),
                            Component.literal("地标名称"));
            landmarkTitleField.setLandmarkLimit(24);
            landmarkTitleField.setValue(savedLmTitle);
            landmarkTitleField.setScissorMapper(this::applyScaledScissor);
            addWidget(landmarkTitleField);

            landmarkMessageField =
                    new ParchmentTextField(
                            this.font,
                            leftX,
                            bookTop + 87,
                            PAGE_W,
                            44,
                            false,
                            Component.literal("写一句给路过旅人的邀约…"),
                            Component.literal("邀约寄语"));
            landmarkMessageField.setLandmarkLimit(60);
            landmarkMessageField.setValue(savedLmMessage);
            landmarkMessageField.setScissorMapper(this::applyScaledScissor);
            addWidget(landmarkMessageField);

            landmarkSignField =
                    new ParchmentTextField(
                            this.font,
                            leftX,
                            bookTop + 144,
                            PAGE_W,
                            18,
                            true,
                            Component.literal("可选，附近传石名称或路标"),
                            Component.literal("传石路标"));
            landmarkSignField.setLandmarkLimit(24);
            landmarkSignField.setValue(savedLmSign);
            landmarkSignField.setScissorMapper(this::applyScaledScissor);
            addWidget(landmarkSignField);

            if (landmarkReadOnly()) {
                setFocused(null);
            } else if (lmSignWasFocused) {
                setFocused(landmarkSignField);
            } else if (lmMsgWasFocused) {
                setFocused(landmarkMessageField);
            } else if (lmTitleWasFocused) {
                setFocused(landmarkTitleField);
            }
            ensureLandmarkPhotoPreviewLoaded();
            return;
        }

        if (spreadIndex == 0) {
            if (editingOwnerSettings && ownerOrAdmin) {
                ownerTitleField =
                        new ParchmentTextField(
                                this.font,
                                leftX,
                                bookTop + 46,
                                PAGE_W,
                                20,
                                true,
                                Component.translatable("gui.doorstepguestbook.default_title"),
                                Component.translatable("gui.doorstepguestbook.title_label"));
                ownerTitleField.setCharacterLimit(GuestbookRules.DEFAULT_MAX_TITLE_LENGTH);
                ownerTitleField.setValue(savedTitle);
                ownerTitleField.setScissorMapper(this::applyScaledScissor);
                addWidget(ownerTitleField);

                ownerWelcomeField =
                        new ParchmentTextField(
                                this.font,
                                leftX,
                                bookTop + 82,
                                PAGE_W,
                                58,
                                false,
                                Component.translatable("gui.doorstepguestbook.default_welcome"),
                                Component.translatable("gui.doorstepguestbook.welcome_label"));
                ownerWelcomeField.setCharacterLimit(maxWelcomeLength);
                ownerWelcomeField.setValue(savedWelcome);
                ownerWelcomeField.setScissorMapper(this::applyScaledScissor);
                addWidget(ownerWelcomeField);

                if (welcomeWasFocused) {
                    setFocused(ownerWelcomeField);
                } else if (titleWasFocused) {
                    setFocused(ownerTitleField);
                }
            }

            boolean canSign = data.isAcceptingMessages() || ownerOrAdmin;
            if (canSign) {
                noteField =
                        new ParchmentTextField(
                                this.font,
                                rightX,
                                bookTop + 40,
                                PAGE_W,
                                76,
                                false,
                                Component.translatable("gui.doorstepguestbook.message_placeholder"),
                                Component.translatable("gui.doorstepguestbook.leave_note"));
                noteField.setCharacterLimit(maxMessageLength);
                noteField.setValue(savedNote);
                noteField.setScissorMapper(this::applyScaledScissor);
                addWidget(noteField);

                if (noteWasFocused && !titleWasFocused && !welcomeWasFocused) {
                    setFocused(noteField);
                }
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        clickZones.clear();
        renderBackground(graphics);

        long now = Util.getMillis();
        float openT = Mth.clamp((now - openedAtMs) / (float) OPEN_ANIM_MS, 0.0F, 1.0F);
        float openEase = 1.0F - (1.0F - openT) * (1.0F - openT) * (1.0F - openT);
        float openScale = 0.96F + 0.04F * openEase;
        float slideY = (1.0F - openEase) * 8.0F;
        float openAlpha = 0.25F + 0.75F * openEase;

        this.lastRenderScale = uiScale * openScale;
        this.lastSlideY = slideY;

        int localMouseX = (int) Math.round(screenToLocalX(mouseX));
        int localMouseY = (int) Math.round(screenToLocalY(mouseY));

        float cx = this.width * 0.5F;
        float cy = this.height * 0.5F;

        graphics.pose().pushPose();
        graphics.pose().translate(cx, cy + slideY, 0.0F);
        graphics.pose().scale(lastRenderScale, lastRenderScale, 1.0F);
        graphics.pose().translate(-cx, -cy, 0.0F);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, openAlpha);

        // 1. Inactive bookmark tabs sit slightly behind the hardcover top edge
        drawBookmarkTabs(graphics, localMouseX, localMouseY, false);

        // 2. Wood-matched leather hardcover (outer drop shadow, gold corners, silk ribbon)
        GuestbookUiAtlas.drawBookCover(graphics, wood, bookLeft, bookTop);

        // 3. Handcrafted parchment spread (layered page edges, cotton texture, sewn spine)
        GuestbookUiAtlas.drawBookPages(graphics, bookLeft, bookTop);

        // 4. Active bookmark tab rises seamlessly from the top page edge
        drawBookmarkTabs(graphics, localMouseX, localMouseY, true);

        // 5. Spread body content (扉页 / 留言 / 地标 all share the exact same hardcover book)
        if (landmarkOpen()) {
            renderLandmarkBookSpread(graphics, localMouseX, localMouseY, now);
        } else if (spreadIndex == 0) {
            renderCoverSpread(graphics, localMouseX, localMouseY, now);
        } else {
            renderEntriesSpread(graphics, localMouseX, localMouseY, now);
        }

        // 6. Integrated parchment text fields (zero vanilla black boxes)
        renderCustomTextFields(graphics, localMouseX, localMouseY, partialTick);

        // 7. Close brass clasp button & bottom page-turn curls + page indicator
        drawCloseButton(graphics, localMouseX, localMouseY);
        if (!viewingLandmarkTab) {
            drawPageTurnFooter(graphics, localMouseX, localMouseY);
        }

        // 8. Soft curved light-sweep overlay during page flip
        drawPageSweepOverlay(graphics, now);

        // 9. Floating toast banner above the book
        drawFeedbackToast(graphics, now);

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        graphics.pose().popPose();

        // 10. Crisp unscaled hover tooltip on top
        for (int i = clickZones.size() - 1; i >= 0; i--) {
            ClickZone zone = clickZones.get(i);
            if (zone.tooltip != null && zone.contains(localMouseX, localMouseY)) {
                graphics.renderTooltip(this.font, zone.tooltip, mouseX, mouseY);
                break;
            }
        }
    }

    private void renderCustomTextFields(
            GuiGraphics g, int localMouseX, int localMouseY, float partialTick) {
        if (landmarkOpen()) {
            if (landmarkTitleField != null) {
                landmarkTitleField.render(g, localMouseX, localMouseY, partialTick);
            }
            if (landmarkMessageField != null) {
                landmarkMessageField.render(g, localMouseX, localMouseY, partialTick);
            }
            if (landmarkSignField != null) {
                landmarkSignField.render(g, localMouseX, localMouseY, partialTick);
            }
            return;
        }
        if (ownerTitleField != null) {
            ownerTitleField.render(g, localMouseX, localMouseY, partialTick);
        }
        if (ownerWelcomeField != null) {
            ownerWelcomeField.render(g, localMouseX, localMouseY, partialTick);
        }
        if (noteField != null) {
            noteField.render(g, localMouseX, localMouseY, partialTick);
        }
    }

    private void drawBookmarkTabs(GuiGraphics g, int mouseX, int mouseY, boolean drawActiveOnly) {
        boolean landmarkVisible =
                ownerOrAdmin && LandmarkOwnerSession.isLandmarkTabVisible(blockPos);
        boolean coverActive = !viewingLandmarkTab && spreadIndex == 0;
        boolean entriesActive = !viewingLandmarkTab && spreadIndex > 0;

        drawSingleTab(
                g,
                "tab_cover",
                bookLeft + 26,
                54,
                Component.translatable("gui.doorstepguestbook.tab_cover"),
                coverActive,
                drawActiveOnly,
                mouseX,
                mouseY,
                () -> {
                    persistLandmarkDraft();
                    viewingLandmarkTab = false;
                    confirmWithdrawPending = false;
                    landmarkGuide.dismissWithoutComplete();
                    if (spreadIndex != 0) {
                        goToSpread(0);
                    } else {
                        rebuildWidgets();
                    }
                });

        drawSingleTab(
                g,
                "tab_entries",
                bookLeft + 84,
                72,
                Component.translatable(
                        "gui.doorstepguestbook.tab_entries", data.getEntries().size()),
                entriesActive,
                drawActiveOnly,
                mouseX,
                mouseY,
                () -> {
                    persistLandmarkDraft();
                    viewingLandmarkTab = false;
                    confirmWithdrawPending = false;
                    landmarkGuide.dismissWithoutComplete();
                    if (spreadIndex == 0) {
                        goToSpread(1);
                    } else {
                        rebuildWidgets();
                    }
                });

        if (landmarkVisible) {
            drawSingleTab(
                    g,
                    "tab_landmark",
                    bookLeft + BOOK_W - 80,
                    54,
                    Component.literal("地标"),
                    viewingLandmarkTab,
                    drawActiveOnly,
                    mouseX,
                    mouseY,
                    () -> {
                        if (!viewingLandmarkTab) {
                            viewingLandmarkTab = true;
                            setFocused(null);
                            pressedZoneId = null;
                            editingOwnerSettings = false;
                            confirmWithdrawPending = false;
                            playUiSound(SoundEvents.BOOK_PAGE_TURN, 1.05F);
                            syncLandmarkFieldsFromSession(false);
                            rebuildWidgets();
                            ensureLandmarkPhotoPreviewLoaded();
                        }
                    });
        }
    }

    private void drawSingleTab(
            GuiGraphics g,
            String id,
            int x,
            int w,
            Component label,
            boolean active,
            boolean drawActiveOnly,
            int mouseX,
            int mouseY,
            Runnable onClick) {
        if (active != drawActiveOnly) {
            return;
        }
        int y = active ? (bookTop - 16) : (bookTop - 14);
        int h = GuestbookUiAtlas.TAB_H;
        boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < bookTop + 2;
        GuestbookUiAtlas.drawBookmarkTab(g, x, y, w, h, active, hovered);
        int textColor =
                active
                        ? GuestbookUiAtlas.INK_TITLE
                        : (hovered ? GuestbookUiAtlas.INK_BODY : GuestbookUiAtlas.INK_MUTED);
        drawCenteredTrimmed(
                g, label.getString(), x + w / 2, y + (active ? 5 : 3), w - 8, textColor);
        clickZones.add(new ClickZone(id, x, y, w, bookTop - y + 2, null, true, onClick));
    }

    private void drawCloseButton(GuiGraphics g, int mouseX, int mouseY) {
        int x = bookLeft + BOOK_W - 14;
        int y = bookTop - 4;
        int size = GuestbookUiAtlas.CLOSE_SIZE;
        GuestbookUiAtlas.ControlState state =
                resolveControlState("btn_close", x, y, size, size, true, mouseX, mouseY);
        GuestbookUiAtlas.drawCloseButton(g, x, y, state);
        clickZones.add(
                new ClickZone(
                        "btn_close",
                        x,
                        y,
                        size,
                        size,
                        Component.translatable("gui.doorstepguestbook.btn_close"),
                        true,
                        () -> {
                            playUiSound(SoundEvents.BOOK_PAGE_TURN, 0.9F);
                            onClose();
                        }));
    }

    private void renderCoverSpread(GuiGraphics g, int mouseX, int mouseY, long now) {
        int leftX = bookLeft + LEFT_PAGE_OFFSET_X;
        int rightX = bookLeft + RIGHT_PAGE_OFFSET_X;

        if (editingOwnerSettings && ownerOrAdmin) {
            renderOwnerSettingsPage(g, leftX, mouseX, mouseY);
        } else {
            renderCoverIntroPage(g, leftX, mouseX, mouseY);
        }

        renderVisitorComposerPage(g, rightX, mouseX, mouseY, now);
    }

    private void renderOwnerSettingsPage(GuiGraphics g, int leftX, int mouseX, int mouseY) {
        drawCenteredTrimmed(
                g,
                Component.translatable("gui.doorstepguestbook.btn_edit_owner").getString(),
                leftX + PAGE_W / 2,
                bookTop + 20,
                PAGE_W,
                GuestbookUiAtlas.INK_TITLE);
        g.drawString(
                this.font,
                Component.translatable("gui.doorstepguestbook.title_label"),
                leftX + 1,
                bookTop + 36,
                GuestbookUiAtlas.INK_MUTED,
                false);
        g.drawString(
                this.font,
                Component.translatable("gui.doorstepguestbook.welcome_label"),
                leftX + 1,
                bookTop + 71,
                GuestbookUiAtlas.INK_MUTED,
                false);

        Component toggleLabel =
                Component.translatable(
                        editAcceptingFlag
                                ? "gui.doorstepguestbook.toggle_open"
                                : "gui.doorstepguestbook.toggle_closed");
        drawAtlasButton(
                g,
                "owner_toggle",
                leftX,
                bookTop + 144,
                PAGE_W,
                18,
                editAcceptingFlag
                        ? GuestbookUiAtlas.ButtonVariant.STATUS
                        : GuestbookUiAtlas.ButtonVariant.PRIMARY,
                true,
                toggleLabel,
                mouseX,
                mouseY,
                () -> {
                    editAcceptingFlag = !editAcceptingFlag;
                    playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.05F);
                },
                null);

        int halfW = (PAGE_W - 6) / 2;
        drawAtlasButton(
                g,
                "owner_save",
                leftX,
                bookTop + 166,
                halfW,
                20,
                GuestbookUiAtlas.ButtonVariant.STATUS,
                true,
                Component.translatable("gui.doorstepguestbook.btn_save"),
                mouseX,
                mouseY,
                this::submitOwnerSettings,
                null);
        drawAtlasButton(
                g,
                "owner_cancel",
                leftX + halfW + 6,
                bookTop + 166,
                halfW,
                20,
                GuestbookUiAtlas.ButtonVariant.SECONDARY,
                true,
                Component.translatable("gui.doorstepguestbook.btn_cancel"),
                mouseX,
                mouseY,
                () -> {
                    editingOwnerSettings = false;
                    playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.95F);
                    rebuildWidgets();
                },
                null);
    }

    private void renderCoverIntroPage(GuiGraphics g, int leftX, int mouseX, int mouseY) {
        String titleStr =
                data.getTitle().isEmpty()
                        ? Component.translatable("gui.doorstepguestbook.default_title").getString()
                        : data.getTitle();
        drawCenteredTrimmed(
                g, titleStr, leftX + PAGE_W / 2, bookTop + 22, PAGE_W, GuestbookUiAtlas.INK_TITLE);
        GuestbookUiAtlas.drawTitleDivider(
                g, leftX + (PAGE_W - GuestbookUiAtlas.DIVIDER_W) / 2, bookTop + 34);

        // Host portrait frame + host name + status indicator dot
        PlayerHeadCache.drawFramedHead(
                g, data.getOwnerUuid(), data.getOwnerName(), leftX, bookTop + 46, true);
        Component hostText =
                Component.translatable(
                        "gui.doorstepguestbook.owner_by",
                        data.getOwnerName().isEmpty() ? "?" : data.getOwnerName());
        g.drawString(
                this.font,
                trimToWidth(hostText.getString(), PAGE_W - 30),
                leftX + 29,
                bookTop + 48,
                GuestbookUiAtlas.INK_BODY,
                false);

        boolean open = data.isAcceptingMessages();
        GuestbookUiAtlas.drawStatusDot(g, leftX + 29, bookTop + 60, open);
        Component status =
                Component.translatable(
                        open
                                ? "gui.doorstepguestbook.status_open"
                                : "gui.doorstepguestbook.status_closed");
        g.drawString(
                this.font,
                trimToWidth(status.getString(), PAGE_W - 41),
                leftX + 40,
                bookTop + 60,
                open ? GuestbookUiAtlas.INK_SUCCESS : GuestbookUiAtlas.INK_ACCENT,
                false);

        // Welcome message parchment card (9-slice)
        GuestbookUiAtlas.drawNoteCard(g, leftX, bookTop + 76, PAGE_W, 66, false);
        Component welcomeComp =
                data.getWelcomeMessage().isEmpty()
                        ? Component.translatable("gui.doorstepguestbook.default_welcome")
                        : Component.literal(data.getWelcomeMessage());
        drawClippedWordWrap(
                g,
                welcomeComp,
                leftX + 8,
                bookTop + 83,
                PAGE_W - 16,
                5,
                10,
                GuestbookUiAtlas.INK_BODY);

        // Visitor stats with miniature journal icon
        GuestbookUiAtlas.drawMiniIcon(g, leftX + 1, bookTop + 148, GuestbookUiAtlas.ICON_BOOK_U);
        Component stats =
                Component.translatable(
                        "gui.doorstepguestbook.stats",
                        data.getEntries().size(),
                        data.getUniqueVisitorCount());
        g.drawString(
                this.font,
                trimToWidth(stats.getString(), PAGE_W - 16),
                leftX + 14,
                bookTop + 149,
                GuestbookUiAtlas.INK_MUTED,
                false);

        // Bottom cover action bar
        if (ownerOrAdmin) {
            int halfW = (PAGE_W - 6) / 2;
            drawAtlasButton(
                    g,
                    "cover_edit",
                    leftX,
                    bookTop + 166,
                    halfW,
                    20,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    true,
                    Component.translatable("gui.doorstepguestbook.btn_edit_owner"),
                    mouseX,
                    mouseY,
                    () -> {
                        editingOwnerSettings = true;
                        editAcceptingFlag = data.isAcceptingMessages();
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F);
                        rebuildWidgets();
                    },
                    null);
            drawAtlasButton(
                    g,
                    "cover_browse",
                    leftX + halfW + 6,
                    bookTop + 166,
                    halfW,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    true,
                    Component.translatable("gui.doorstepguestbook.btn_browse"),
                    mouseX,
                    mouseY,
                    () -> goToSpread(1),
                    null);
        } else {
            drawAtlasButton(
                    g,
                    "cover_browse",
                    leftX,
                    bookTop + 166,
                    PAGE_W,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    true,
                    Component.translatable("gui.doorstepguestbook.btn_browse"),
                    mouseX,
                    mouseY,
                    () -> goToSpread(1),
                    null);
        }
    }

    private void renderVisitorComposerPage(
            GuiGraphics g, int rightX, int mouseX, int mouseY, long now) {
        GuestbookUiAtlas.drawMiniIcon(g, rightX, bookTop + 21, GuestbookUiAtlas.ICON_QUILL_U);
        g.drawString(
                this.font,
                Component.translatable("gui.doorstepguestbook.leave_note"),
                rightX + 13,
                bookTop + 22,
                GuestbookUiAtlas.INK_TITLE,
                false);

        boolean canSign = data.isAcceptingMessages() || ownerOrAdmin;
        if (!canSign) {
            GuestbookUiAtlas.drawTitleDivider(
                    g, rightX + (PAGE_W - GuestbookUiAtlas.DIVIDER_W) / 2, bookTop + 34);
            GuestbookUiAtlas.drawNoteCard(g, rightX, bookTop + 54, PAGE_W, 72, false);
            GuestbookUiAtlas.drawStatusDot(g, rightX + 10, bookTop + 66, false);
            drawClippedWordWrap(
                    g,
                    Component.translatable("gui.doorstepguestbook.closed_hint"),
                    rightX + 22,
                    bookTop + 65,
                    PAGE_W - 32,
                    4,
                    11,
                    GuestbookUiAtlas.INK_MUTED);
            return;
        }

        // Character counter & warm hairline progress bar
        int currentLen = noteField == null ? 0 : noteField.getValue().length();
        float ratio = Mth.clamp(currentLen / (float) Math.max(1, maxMessageLength), 0.0F, 1.0F);
        int counterColor =
                currentLen >= maxMessageLength
                        ? GuestbookUiAtlas.INK_ACCENT
                        : (ratio >= 0.85F
                                ? GuestbookUiAtlas.INK_WARNING
                                : GuestbookUiAtlas.INK_MUTED);
        String counter = currentLen + "/" + maxMessageLength;
        g.drawString(
                this.font,
                counter,
                rightX + PAGE_W - this.font.width(counter),
                bookTop + 22,
                counterColor,
                false);

        int barY = bookTop + 34;
        g.fill(rightX, barY, rightX + PAGE_W, barY + 2, 0x229B825E);
        int filledW = Math.round(PAGE_W * ratio);
        if (filledW > 0) {
            int barFill =
                    currentLen >= maxMessageLength
                            ? 0xCCB5383B
                            : (ratio >= 0.85F ? 0xCCD07A2A : 0xB8C89B42);
            g.fill(rightX, barY, rightX + filledW, barY + 2, barFill);
        }

        // Stamp picker header with selected stamp name echo
        Component pickPrefix = Component.translatable("gui.doorstepguestbook.pick_stamp");
        g.drawString(
                this.font, pickPrefix, rightX, bookTop + 122, GuestbookUiAtlas.INK_MUTED, false);
        int prefixW = this.font.width(pickPrefix);
        Component stampName = Component.translatable(selectedStamp.translationKey());
        g.drawString(
                this.font,
                stampName,
                rightX + prefixW + 2,
                bookTop + 122,
                selectedStamp == GuestbookStamp.NONE
                        ? GuestbookUiAtlas.INK_PLACEHOLDER
                        : GuestbookUiAtlas.INK_BODY,
                false);

        // 7 stamp slots (20x20, 1px gap, total width 146px neatly centered inside 148px)
        GuestbookStamp[] stamps = GuestbookStamp.values();
        int slotSize = GuestbookUiAtlas.STAMP_SLOT_SIZE;
        int gap = 1;
        int rowStartX = rightX + 1;
        int rowY = bookTop + 134;
        for (int i = 0; i < stamps.length; i++) {
            GuestbookStamp st = stamps[i];
            int cx = rowStartX + i * (slotSize + gap);
            boolean sel = st == selectedStamp;
            boolean hovered =
                    mouseX >= cx
                            && mouseX < cx + slotSize
                            && mouseY >= rowY
                            && mouseY < rowY + slotSize;

            GuestbookUiAtlas.drawStampSlot(g, cx, rowY, sel, hovered);

            float stampScale = sel ? springStampScale(stampPickBounceAtMs, now) : 1.0F;
            if (Math.abs(stampScale - 1.0F) > 0.002F) {
                float scx = cx + slotSize * 0.5F;
                float scy = rowY + slotSize * 0.5F;
                g.pose().pushPose();
                g.pose().translate(scx, scy, 0.0F);
                g.pose().scale(stampScale, stampScale, 1.0F);
                g.pose().translate(-scx, -scy, 0.0F);
                PixelStampRenderer.drawPickerStamp(g, st, cx + 2, rowY + 2, 16);
                g.pose().popPose();
            } else {
                PixelStampRenderer.drawPickerStamp(g, st, cx + 2, rowY + 2, 16);
            }

            clickZones.add(
                    new ClickZone(
                            "stamp_" + st.getId(),
                            cx,
                            rowY,
                            slotSize,
                            slotSize,
                            Component.translatable(st.translationKey()),
                            true,
                            () -> {
                                selectedStamp = st;
                                stampPickBounceAtMs = Util.getMillis();
                                playUiSound(SoundEvents.BOOK_PUT, 1.25F);
                            }));
        }

        // Primary Sign & Stamp button (with disabled cooldown state & post-sign bounce)
        int cdSec = getCooldownRemainingSec();
        boolean coolingDown = cdSec > 0;
        Component submitLabel =
                coolingDown
                        ? Component.translatable("gui.doorstepguestbook.cooldown_hint", cdSec)
                        : Component.translatable("gui.doorstepguestbook.btn_sign");
        boolean justSigned = (now - submitBounceAtMs) < STAMP_SPRING_MS;
        GuestbookUiAtlas.ButtonVariant variant =
                justSigned
                        ? GuestbookUiAtlas.ButtonVariant.STATUS
                        : GuestbookUiAtlas.ButtonVariant.PRIMARY;

        drawAtlasButton(
                g,
                "btn_sign",
                rightX,
                bookTop + 166,
                PAGE_W,
                20,
                variant,
                !coolingDown,
                submitLabel,
                mouseX,
                mouseY,
                this::submitVisitorNote,
                null);
    }

    private void renderEntriesSpread(GuiGraphics g, int mouseX, int mouseY, long now) {
        List<GuestbookEntry> sorted = data.getSortedEntries();
        int leftX = bookLeft + LEFT_PAGE_OFFSET_X;
        int rightX = bookLeft + RIGHT_PAGE_OFFSET_X;

        if (sorted.isEmpty()) {
            GuestbookUiAtlas.drawNoteCard(g, leftX, bookTop + 44, PAGE_W, 82, false);
            GuestbookUiAtlas.drawMiniIcon(
                    g, leftX + PAGE_W / 2 - 5, bookTop + 56, GuestbookUiAtlas.ICON_QUILL_U);
            drawClippedWordWrap(
                    g,
                    Component.translatable("gui.doorstepguestbook.no_entries"),
                    leftX + 12,
                    bookTop + 72,
                    PAGE_W - 24,
                    4,
                    11,
                    GuestbookUiAtlas.INK_MUTED);
            drawAtlasButton(
                    g,
                    "empty_back_cover",
                    leftX + 14,
                    bookTop + 142,
                    PAGE_W - 28,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    true,
                    Component.translatable("gui.doorstepguestbook.btn_cover"),
                    mouseX,
                    mouseY,
                    () -> goToSpread(0),
                    null);
            return;
        }

        int startIdx = (spreadIndex - 1) * ENTRIES_PER_SPREAD;
        int cardH = 80;
        int cardGap = 6;
        for (int slot = 0; slot < ENTRIES_PER_SPREAD; slot++) {
            int entryIdx = startIdx + slot;
            if (entryIdx >= sorted.size()) {
                break;
            }
            boolean onLeft = slot < ENTRIES_PER_PAGE;
            int row = slot % ENTRIES_PER_PAGE;
            int cx = onLeft ? leftX : rightX;
            int cy = bookTop + 20 + row * (cardH + cardGap);
            drawEntryCard(g, sorted.get(entryIdx), cx, cy, PAGE_W, cardH, mouseX, mouseY, now);
        }
    }

    private void drawEntryCard(
            GuiGraphics g,
            GuestbookEntry entry,
            int x,
            int y,
            int w,
            int h,
            int mouseX,
            int mouseY,
            long now) {
        GuestbookUiAtlas.drawNoteCard(g, x, y, w, h, entry.isPinned());

        boolean hoveredCard = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        UUID selfUuid =
                Minecraft.getInstance().player != null
                        ? Minecraft.getInstance().player.getUUID()
                        : null;
        boolean canDelete =
                GuestbookRules.canDeleteEntry(
                        selfUuid,
                        ownerOrAdmin,
                        data.getOwnerUuid(),
                        entry.getAuthorUuid(),
                        allowVisitorDeleteOwn);
        boolean showActions = hoveredCard && (ownerOrAdmin || canDelete);

        // 20x20 vintage portrait frame with 14x14 player face inside
        PlayerHeadCache.drawFramedHead(
                g, entry.getAuthorUuid(), entry.getAuthorName(), x + 6, y + 6, false);

        // Dynamic right reserve so author name never collides with pin badge or hover action bar
        int rightReserve = 10;
        if (showActions) {
            int actionCount = (canDelete ? 1 : 0) + (ownerOrAdmin ? 2 : 0);
            rightReserve = actionCount * 16 + 8;
        } else if (entry.isPinned()) {
            rightReserve = 22;
        }

        String author = trimToWidth(entry.getAuthorName(), w - 32 - rightReserve);
        g.drawString(this.font, author, x + 30, y + 7, GuestbookUiAtlas.INK_TITLE, false);

        String timeStr = TIME_FMT.format(Instant.ofEpochMilli(entry.getCreatedAtEpochMs()));
        g.drawString(this.font, timeStr, x + 30, y + 17, GuestbookUiAtlas.INK_MUTED, false);

        // Top-right corner: mutually exclusive between hover action bar and static pin badge
        if (showActions) {
            int btnY = y + 5;
            int bx = x + w - 19;
            if (canDelete) {
                drawMiniCardAction(
                        g,
                        "del_" + entry.getId(),
                        bx,
                        btnY,
                        GuestbookUiAtlas.ICON_DELETE_GRAY_U,
                        GuestbookUiAtlas.ICON_DELETE_RED_U,
                        false,
                        mouseX,
                        mouseY,
                        Component.translatable("gui.doorstepguestbook.delete_tooltip"),
                        () -> sendManage(entry.getId(), GuestbookBlockEntity.EntryAction.DELETE));
                bx -= 16;
            }
            if (ownerOrAdmin) {
                drawMiniCardAction(
                        g,
                        "thank_" + entry.getId(),
                        bx,
                        btnY,
                        GuestbookUiAtlas.ICON_THANK_GRAY_U,
                        GuestbookUiAtlas.ICON_THANK_RED_U,
                        entry.isThanked(),
                        mouseX,
                        mouseY,
                        Component.translatable("gui.doorstepguestbook.thank_tooltip"),
                        () -> {
                            thankedBounceEntryId = entry.getId();
                            thankedBounceAtMs = Util.getMillis();
                            sendManage(entry.getId(), GuestbookBlockEntity.EntryAction.THANK);
                        });
                bx -= 16;
                drawMiniCardAction(
                        g,
                        "pin_" + entry.getId(),
                        bx,
                        btnY,
                        GuestbookUiAtlas.ICON_PIN_GRAY_U,
                        GuestbookUiAtlas.ICON_PIN_GOLD_U,
                        entry.isPinned(),
                        mouseX,
                        mouseY,
                        Component.translatable("gui.doorstepguestbook.pin_tooltip"),
                        () -> sendManage(entry.getId(), GuestbookBlockEntity.EntryAction.PIN));
            }
        } else if (entry.isPinned()) {
            PixelStampRenderer.drawPinBadge(g, x + w - 19, y + 6);
        }

        // Message body: top lines span full card width; lower lines avoid the stamp / thank seal
        boolean hasStamp = entry.getStamp() != GuestbookStamp.NONE;
        int fullBodyW = w - 14;
        int stampSafeW = hasStamp ? (w - 32) : fullBodyW;
        int maxLines = entry.isThanked() ? 3 : 4;
        drawEntryBodyLines(
                g,
                entry.getMessage(),
                x + 7,
                y + 28,
                fullBodyW,
                stampSafeW,
                maxLines,
                9,
                GuestbookUiAtlas.INK_BODY);

        // Sculpted crimson wax "Thanked" seal in bottom-left
        if (entry.isThanked()) {
            int sealX = x + 6;
            int sealY = y + h - 21;
            float sealScale =
                    entry.getId().equals(thankedBounceEntryId)
                            ? springStampScale(thankedBounceAtMs, now)
                            : 1.0F;
            PixelStampRenderer.drawThankSeal(g, sealX, sealY, sealScale);
            g.drawString(
                    this.font,
                    Component.translatable("gui.doorstepguestbook.thanked_label"),
                    sealX + 20,
                    sealY + 5,
                    GuestbookUiAtlas.INK_ACCENT,
                    false);
        }

        // Hand-stamped tilted visitor seal in bottom-right
        if (hasStamp) {
            PixelStampRenderer.drawStampedMark(
                    g, entry.getStamp(), x + w - 26, y + h - 25, 22, 1.0F);
        }
    }

    private void drawMiniCardAction(
            GuiGraphics g,
            String id,
            int x,
            int y,
            int normalIconU,
            int activeIconU,
            boolean activeState,
            int mouseX,
            int mouseY,
            Component tooltip,
            Runnable onClick) {
        int size = GuestbookUiAtlas.MINI_BTN_SIZE;
        boolean hover = mouseX >= x && mouseX < x + size && mouseY >= y && mouseY < y + size;
        GuestbookUiAtlas.drawMiniActionBg(g, x, y, hover);
        int iconU = (hover || activeState) ? activeIconU : normalIconU;
        GuestbookUiAtlas.drawMiniIcon(g, x + 2, y + 2, iconU);
        clickZones.add(new ClickZone(id, x, y, size, size, tooltip, true, onClick));
    }

    private void drawPageTurnFooter(GuiGraphics g, int mouseX, int mouseY) {
        int totalSpreads = getTotalSpreads();
        int footerY = bookTop + 189;

        if (spreadIndex > 0) {
            int px = bookLeft + 20;
            GuestbookUiAtlas.ControlState state =
                    resolveControlState(
                            "page_prev",
                            px,
                            footerY,
                            GuestbookUiAtlas.CURL_W,
                            GuestbookUiAtlas.CURL_H,
                            true,
                            mouseX,
                            mouseY);
            GuestbookUiAtlas.drawPageCurl(g, px, footerY, true, state);
            clickZones.add(
                    new ClickZone(
                            "page_prev",
                            px,
                            footerY,
                            GuestbookUiAtlas.CURL_W,
                            GuestbookUiAtlas.CURL_H,
                            Component.translatable("gui.doorstepguestbook.prev_page"),
                            true,
                            () -> goToSpread(spreadIndex - 1)));
        }

        if (spreadIndex < totalSpreads - 1) {
            int nx = bookLeft + BOOK_W - 44;
            GuestbookUiAtlas.ControlState state =
                    resolveControlState(
                            "page_next",
                            nx,
                            footerY,
                            GuestbookUiAtlas.CURL_W,
                            GuestbookUiAtlas.CURL_H,
                            true,
                            mouseX,
                            mouseY);
            GuestbookUiAtlas.drawPageCurl(g, nx, footerY, false, state);
            clickZones.add(
                    new ClickZone(
                            "page_next",
                            nx,
                            footerY,
                            GuestbookUiAtlas.CURL_W,
                            GuestbookUiAtlas.CURL_H,
                            Component.translatable("gui.doorstepguestbook.next_page"),
                            true,
                            () -> goToSpread(spreadIndex + 1)));
        }

        Component pageInfo =
                Component.translatable(
                        "gui.doorstepguestbook.page_indicator", spreadIndex + 1, totalSpreads);
        int tw = this.font.width(pageInfo);
        g.drawString(
                this.font,
                pageInfo,
                bookLeft + RIGHT_PAGE_OFFSET_X + (PAGE_W - tw) / 2,
                bookTop + 195,
                GuestbookUiAtlas.INK_MUTED,
                false);
    }

    private void drawPageSweepOverlay(GuiGraphics g, long now) {
        long elapsed = now - pageTurnAtMs;
        if (pageTurnAtMs <= 0L || elapsed >= PAGE_TURN_ANIM_MS) {
            return;
        }
        float t = elapsed / (float) PAGE_TURN_ANIM_MS;
        float ease = 1.0F - (1.0F - t) * (1.0F - t);
        int mid = bookLeft + BOOK_W / 2;
        int halfW = BOOK_W / 2 - 18;
        float bell = (float) Math.sin(t * Math.PI);
        int sweepW = Math.max(8, Math.round(bell * halfW * 0.42F));
        int offset = Math.round((ease - 0.5F) * halfW * (pageTurnDir > 0 ? -1.15F : 1.15F));
        int sx =
                Mth.clamp(
                        mid + offset - sweepW / 2, bookLeft + 16, bookLeft + BOOK_W - 16 - sweepW);
        int shadowAlpha = Math.round(bell * 54.0F);
        int lightAlpha = Math.round(bell * 36.0F);
        g.fill(
                sx,
                bookTop + 14,
                sx + sweepW,
                bookTop + BOOK_H - 14,
                (shadowAlpha << 24) | 0x008A704B);
        int hiX = pageTurnDir > 0 ? sx : (sx + sweepW - Math.max(3, sweepW / 4));
        int hiW = Math.max(3, sweepW / 4);
        g.fill(
                hiX,
                bookTop + 14,
                hiX + hiW,
                bookTop + BOOK_H - 14,
                (lightAlpha << 24) | 0x00FFF6DE);
    }

    private void drawFeedbackToast(GuiGraphics g, long now) {
        if (feedbackText == null || now > feedbackUntilMs) {
            return;
        }
        long elapsed = now - feedbackShownAtMs;
        long remain = feedbackUntilMs - now;
        float fadeIn = Mth.clamp(elapsed / 160.0F, 0.0F, 1.0F);
        float fadeOut = Mth.clamp(remain / 320.0F, 0.0F, 1.0F);
        float alpha = Math.min(fadeIn, fadeOut);
        int liftY = Math.round((1.0F - fadeIn) * 5.0F);

        int tw = this.font.width(feedbackText);
        int dotSize = GuestbookUiAtlas.STATUS_DOT_SIZE;
        int dotGap = 4;
        int contentW = dotSize + dotGap + tw;
        int toastW = Math.max(72, contentW + 22);
        int toastH = 20;
        int px = bookLeft + (BOOK_W - toastW) / 2;
        int py = bookTop - 36 + liftY;
        int contentX = px + (toastW - contentW) / 2;

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        GuestbookUiAtlas.drawToastBg(g, px, py, toastW, toastH);
        GuestbookUiAtlas.drawStatusDot(g, contentX, py + (toastH - dotSize) / 2, !feedbackError);
        int textAlpha = Math.max(16, Math.round(alpha * 255.0F));
        int textColor = (textAlpha << 24) | (feedbackColor & 0x00FFFFFF);
        g.drawString(
                this.font,
                feedbackText,
                contentX + dotSize + dotGap,
                py + (toastH - this.font.lineHeight) / 2 + 1,
                textColor,
                false);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private void drawAtlasButton(
            GuiGraphics g,
            String id,
            int x,
            int y,
            int w,
            int h,
            GuestbookUiAtlas.ButtonVariant variant,
            boolean enabled,
            Component label,
            int mouseX,
            int mouseY,
            Runnable onClick,
            Component tooltip) {
        GuestbookUiAtlas.ControlState state =
                resolveControlState(id, x, y, w, h, enabled, mouseX, mouseY);
        GuestbookUiAtlas.drawButton(g, x, y, w, h, variant, state);

        int textColor =
                switch (variant) {
                    case PRIMARY ->
                            enabled
                                    ? GuestbookUiAtlas.INK_ON_PRIMARY
                                    : GuestbookUiAtlas.INK_ON_PRIMARY_DISABLED;
                    case STATUS ->
                            enabled
                                    ? GuestbookUiAtlas.INK_ON_STATUS
                                    : GuestbookUiAtlas.INK_ON_PRIMARY_DISABLED;
                    case SECONDARY ->
                            enabled ? GuestbookUiAtlas.INK_TITLE : GuestbookUiAtlas.INK_PLACEHOLDER;
                };
        int pressOffset = state == GuestbookUiAtlas.ControlState.PRESSED ? 1 : 0;
        drawCenteredTrimmed(
                g,
                label.getString(),
                x + w / 2,
                y + (h - this.font.lineHeight) / 2 + pressOffset,
                w - 10,
                textColor);
        clickZones.add(new ClickZone(id, x, y, w, h, tooltip, enabled, onClick));
    }

    private GuestbookUiAtlas.ControlState resolveControlState(
            String id, int x, int y, int w, int h, boolean enabled, int mouseX, int mouseY) {
        if (!enabled) {
            return GuestbookUiAtlas.ControlState.DISABLED;
        }
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        if (hover && id.equals(pressedZoneId)) {
            return GuestbookUiAtlas.ControlState.PRESSED;
        }
        return hover ? GuestbookUiAtlas.ControlState.HOVER : GuestbookUiAtlas.ControlState.NORMAL;
    }

    private float springStampScale(long startMs, long now) {
        if (startMs <= 0L) {
            return 1.0F;
        }
        long elapsed = now - startMs;
        if (elapsed <= 0L || elapsed >= STAMP_SPRING_MS) {
            return 1.0F;
        }
        float t = elapsed / (float) STAMP_SPRING_MS;
        if (t < 0.42F) {
            float p = t / 0.42F;
            float ease = 1.0F - (1.0F - p) * (1.0F - p);
            return Mth.lerp(ease, 1.28F, 0.94F);
        }
        float p = (t - 0.42F) / 0.58F;
        float ease = 1.0F - (1.0F - p) * (1.0F - p) * (1.0F - p);
        return Mth.lerp(ease, 0.94F, 1.0F);
    }

    private void drawCenteredTrimmed(
            GuiGraphics g, String text, int centerX, int y, int maxW, int color) {
        String trimmed = trimToWidth(text, maxW);
        int tw = this.font.width(trimmed);
        g.drawString(this.font, trimmed, centerX - tw / 2, y, color, false);
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null) {
            return "";
        }
        if (this.font.width(text) <= maxW) {
            return text;
        }
        return this.font.plainSubstrByWidth(text, Math.max(4, maxW - 6)) + "…";
    }

    private void drawClippedWordWrap(
            GuiGraphics g,
            Component text,
            int x,
            int y,
            int width,
            int maxLines,
            int lineHeight,
            int color) {
        List<FormattedCharSequence> lines = this.font.split(text, Math.max(10, width));
        int limit = Math.min(lines.size(), maxLines);
        for (int i = 0; i < limit; i++) {
            g.drawString(this.font, lines.get(i), x, y + i * lineHeight, color, false);
        }
    }

    private void drawEntryBodyLines(
            GuiGraphics g,
            String rawText,
            int x,
            int y,
            int fullWidth,
            int stampSafeWidth,
            int maxLines,
            int lineHeight,
            int color) {
        if (rawText == null || rawText.isEmpty()) {
            return;
        }
        String remaining = rawText.replace("\r\n", "\n").replace('\r', '\n');
        int drawn = 0;
        while (!remaining.isEmpty() && drawn < maxLines) {
            boolean isLastAllowed = (drawn == maxLines - 1);
            int allowedW =
                    (drawn >= 2 && (isLastAllowed || drawn >= 3)) ? stampSafeWidth : fullWidth;
            int nlIdx = remaining.indexOf('\n');
            String paragraph = nlIdx >= 0 ? remaining.substring(0, nlIdx) : remaining;

            String line;
            String restOfParagraph;
            if (this.font.width(paragraph) <= allowedW) {
                line = paragraph;
                restOfParagraph = "";
            } else {
                String fit = this.font.plainSubstrByWidth(paragraph, Math.max(10, allowedW));
                // Prefer breaking cleanly on the last space for English prose
                int lastSpace = fit.lastIndexOf(' ');
                if (lastSpace > fit.length() / 2) {
                    line = fit.substring(0, lastSpace);
                    restOfParagraph = paragraph.substring(lastSpace + 1);
                } else {
                    line = fit;
                    restOfParagraph = paragraph.substring(fit.length());
                }
            }

            boolean hasMore = !restOfParagraph.isEmpty() || nlIdx >= 0;
            if (isLastAllowed && hasMore) {
                line = trimToWidth(line + "…", allowedW);
            }
            g.drawString(this.font, line, x, y + drawn * lineHeight, color, false);
            drawn++;

            if (!restOfParagraph.isEmpty()) {
                remaining =
                        nlIdx >= 0 ? restOfParagraph + remaining.substring(nlIdx) : restOfParagraph;
            } else if (nlIdx >= 0) {
                remaining = remaining.substring(nlIdx + 1);
            } else {
                remaining = "";
            }
        }
    }

    private void goToSpread(int target) {
        int clamped = Mth.clamp(target, 0, getTotalSpreads() - 1);
        if (clamped == spreadIndex) {
            return;
        }
        pageTurnDir = clamped > spreadIndex ? 1 : -1;
        pageTurnAtMs = Util.getMillis();
        spreadIndex = clamped;
        editingOwnerSettings = false;
        pressedZoneId = null;
        playUiSound(SoundEvents.BOOK_PAGE_TURN, 1.0F);
        rebuildWidgets();
    }

    private void submitVisitorNote() {
        if (noteField == null) {
            return;
        }
        if (getCooldownRemainingSec() > 0) {
            showFeedback(
                    S2CGuestbookFeedbackPacket.Kind.COOLDOWN,
                    String.valueOf(getCooldownRemainingSec()));
            return;
        }
        String text = noteField.getValue().trim();
        if (text.isEmpty()) {
            showFeedback(S2CGuestbookFeedbackPacket.Kind.EMPTY_OR_FULL, "");
            return;
        }
        ModNetwork.sendToServer(new C2SAddEntryPacket(blockPos, text, selectedStamp));
    }

    private void submitOwnerSettings() {
        String title = ownerTitleField == null ? data.getTitle() : ownerTitleField.getValue();
        String welcome =
                ownerWelcomeField == null ? data.getWelcomeMessage() : ownerWelcomeField.getValue();
        ModNetwork.sendToServer(
                new C2SUpdateOwnerSettingsPacket(blockPos, title, welcome, editAcceptingFlag));
    }

    private void sendManage(UUID entryId, GuestbookBlockEntity.EntryAction action) {
        playUiSound(SoundEvents.BOOK_PUT, 1.15F);
        ModNetwork.sendToServer(new C2SManageEntryPacket(blockPos, entryId, action));
    }

    // === Adaptive Scale Coordinate Mapping ===

    private double screenToLocalX(double screenX) {
        float cx = this.width * 0.5F;
        return cx + (screenX - cx) / Math.max(0.25F, lastRenderScale);
    }

    private double screenToLocalY(double screenY) {
        float cy = this.height * 0.5F;
        return cy + (screenY - cy - lastSlideY) / Math.max(0.25F, lastRenderScale);
    }

    private void applyScaledScissor(GuiGraphics g, int lx1, int ly1, int lx2, int ly2) {
        float cx = this.width * 0.5F;
        float cy = this.height * 0.5F;
        int sx1 = Math.round(cx + (lx1 - cx) * lastRenderScale);
        int sy1 = Math.round(cy + (ly1 - cy) * lastRenderScale + lastSlideY);
        int sx2 = Math.round(cx + (lx2 - cx) * lastRenderScale);
        int sy2 = Math.round(cy + (ly2 - cy) * lastRenderScale + lastSlideY);
        g.enableScissor(sx1, sy1, sx2, sy2);
    }

    private boolean isAnyTextFieldFocused() {
        return (noteField != null && noteField.isFocused())
                || (ownerTitleField != null && ownerTitleField.isFocused())
                || (ownerWelcomeField != null && ownerWelcomeField.isFocused())
                || (landmarkTitleField != null && landmarkTitleField.isFocused())
                || (landmarkMessageField != null && landmarkMessageField.isFocused())
                || (landmarkSignField != null && landmarkSignField.isFocused());
    }

    // === Mouse & Keyboard Events ===

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double lx = screenToLocalX(mouseX);
        double ly = screenToLocalY(mouseY);

        if (button == 0) {
            // 1. Check custom parchment text fields first for crisp focus switching
            ParchmentTextField hitField = findTextFieldAt(lx, ly);
            if (hitField != null && (!landmarkOpen() || !landmarkReadOnly())) {
                setFocused(hitField);
                pressedZoneId = null;
                return hitField.mouseClicked(lx, ly, button);
            }
            // Clicking elsewhere clears keyboard focus from text inputs
            if (isAnyTextFieldFocused()) {
                setFocused(null);
            }

            // 2. Track pressed interactive zone (top-most first)
            for (int i = clickZones.size() - 1; i >= 0; i--) {
                ClickZone zone = clickZones.get(i);
                if (zone.enabled && zone.contains((int) Math.round(lx), (int) Math.round(ly))) {
                    pressedZoneId = zone.id;
                    return true;
                }
            }
        }
        return super.mouseClicked(lx, ly, button);
    }

    @Override
    public boolean mouseDragged(
            double mouseX, double mouseY, int button, double dragX, double dragY) {
        double lx = screenToLocalX(mouseX);
        double ly = screenToLocalY(mouseY);
        double scaledDx = dragX / Math.max(0.25F, lastRenderScale);
        double scaledDy = dragY / Math.max(0.25F, lastRenderScale);
        if (getFocused() instanceof ParchmentTextField field) {
            if (field.mouseDragged(lx, ly, button, scaledDx, scaledDy)) {
                return true;
            }
        }
        return super.mouseDragged(lx, ly, button, scaledDx, scaledDy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        double lx = screenToLocalX(mouseX);
        double ly = screenToLocalY(mouseY);

        if (button == 0 && pressedZoneId != null) {
            String targetId = pressedZoneId;
            pressedZoneId = null;
            for (int i = clickZones.size() - 1; i >= 0; i--) {
                ClickZone zone = clickZones.get(i);
                if (zone.enabled
                        && zone.id.equals(targetId)
                        && zone.contains((int) Math.round(lx), (int) Math.round(ly))) {
                    zone.onClick.run();
                    return true;
                }
            }
            return true;
        }

        if (getFocused() instanceof ParchmentTextField field) {
            if (field.mouseReleased(lx, ly, button)) {
                return true;
            }
        }
        return super.mouseReleased(lx, ly, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        double lx = screenToLocalX(mouseX);
        double ly = screenToLocalY(mouseY);

        // Give scrollable multiline text field priority when hovered
        ParchmentTextField hoveredField = findTextFieldAt(lx, ly);
        if (hoveredField != null && hoveredField.mouseScrolled(lx, ly, delta)) {
            return true;
        }
        if (landmarkOpen()) {
            return true;
        }

        // Smooth wheel page flipping with debounce
        long now = Util.getMillis();
        if (Math.abs(delta) > 0.01 && (now - lastScrollTurnMs) >= SCROLL_TURN_DEBOUNCE_MS) {
            int dir = delta < 0 ? 1 : -1;
            int target = Mth.clamp(spreadIndex + dir, 0, getTotalSpreads() - 1);
            if (target != spreadIndex) {
                lastScrollTurnMs = now;
                goToSpread(target);
                return true;
            }
        }
        return super.mouseScrolled(lx, ly, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (landmarkOpen()) {
                if (confirmWithdrawPending) {
                    confirmWithdrawPending = false;
                    return true;
                }
                if (landmarkGuide.isActive()) {
                    landmarkGuide.dismissWithoutComplete();
                    return true;
                }
            }
            onClose();
            return true;
        }

        if (landmarkOpen() && keyCode == GLFW.GLFW_KEY_TAB && !landmarkReadOnly()) {
            boolean reverse = Screen.hasShiftDown();
            if (landmarkTitleField != null && landmarkTitleField.isFocused()) {
                setFocused(reverse ? landmarkSignField : landmarkMessageField);
            } else if (landmarkMessageField != null && landmarkMessageField.isFocused()) {
                setFocused(reverse ? landmarkTitleField : landmarkSignField);
            } else if (landmarkSignField != null && landmarkSignField.isFocused()) {
                setFocused(reverse ? landmarkMessageField : landmarkTitleField);
            } else {
                setFocused(reverse ? landmarkSignField : landmarkTitleField);
            }
            return true;
        }

        if (isAnyTextFieldFocused()) {
            // Smooth Tab switch between owner title & welcome boxes
            if (keyCode == GLFW.GLFW_KEY_TAB
                    && editingOwnerSettings
                    && ownerTitleField != null
                    && ownerWelcomeField != null) {
                setFocused(ownerTitleField.isFocused() ? ownerWelcomeField : ownerTitleField);
                return true;
            }
            if (getFocused() != null && getFocused().keyPressed(keyCode, scanCode, modifiers)) {
                if (landmarkOpen()) persistLandmarkDraft();
                return true;
            }
            // Intercept inventory key (E) while typing so screen is never closed accidentally
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.keyInventory.matches(keyCode, scanCode)) {
                return true;
            }
            return true;
        }

        if (!landmarkOpen()) {
            // Keyboard spread navigation when no text field has focus
            if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
                goToSpread(spreadIndex - 1);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
                goToSpread(spreadIndex + 1);
                return true;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.keyInventory.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (landmarkOpen() && (landmarkReadOnly() || !(getFocused() instanceof ParchmentTextField)))
            return true;
        if (getFocused() instanceof ParchmentTextField field) {
            if (field.charTyped(codePoint, modifiers)) {
                if (landmarkOpen()) persistLandmarkDraft();
                return true;
            }
        }
        return super.charTyped(codePoint, modifiers);
    }

    private ParchmentTextField findTextFieldAt(double lx, double ly) {
        if (landmarkOpen()) {
            if (landmarkTitleField != null && landmarkTitleField.isMouseOver(lx, ly)) {
                return landmarkTitleField;
            }
            if (landmarkMessageField != null && landmarkMessageField.isMouseOver(lx, ly)) {
                return landmarkMessageField;
            }
            if (landmarkSignField != null && landmarkSignField.isMouseOver(lx, ly)) {
                return landmarkSignField;
            }
            return null;
        }
        if (noteField != null && noteField.isMouseOver(lx, ly)) {
            return noteField;
        }
        if (ownerTitleField != null && ownerTitleField.isMouseOver(lx, ly)) {
            return ownerTitleField;
        }
        if (ownerWelcomeField != null && ownerWelcomeField.isMouseOver(lx, ly)) {
            return ownerWelcomeField;
        }
        return null;
    }

    // Owner landmark spread

    private void syncLandmarkFieldsFromSession(boolean onlyIfEmpty) {
        var draftOpt = LandmarkOwnerSession.draftFor(blockPos);
        var stateOpt = LandmarkOwnerSession.stateFor(blockPos);
        if (draftOpt.isPresent()) {
            var d = draftOpt.get();
            if (!onlyIfEmpty || landmarkStamp == null || landmarkStamp.isEmpty()) {
                landmarkStamp = d.stamp;
                landmarkIncludePhoto = d.includePhoto;
            }
        } else if (stateOpt.isPresent()) {
            var st = stateOpt.get();
            landmarkStamp = st.stamp();
            landmarkIncludePhoto = false;
        }
    }

    private void persistLandmarkDraft() {
        if (!landmarkOpen() || landmarkReadOnly() || landmarkTitleField == null) {
            return;
        }
        var st = LandmarkOwnerSession.stateFor(blockPos).orElse(null);
        String photoSha = currentLandmarkPhotoSha();
        LandmarkOwnerSession.saveDraft(
                blockPos,
                st != null ? st.deskId() : data.getDeskId(),
                landmarkTitleField.getValue(),
                landmarkMessageField != null ? landmarkMessageField.getValue() : "",
                landmarkSignField != null ? landmarkSignField.getValue() : "",
                landmarkStamp,
                landmarkIncludePhoto,
                photoSha);
    }

    private String currentLandmarkPhotoSha() {
        var draft = LandmarkOwnerSession.draftFor(blockPos).orElse(null);
        if (draft != null && draft.photoSha256 != null && !draft.photoSha256.isEmpty()) {
            return draft.photoSha256;
        }
        var st = LandmarkOwnerSession.stateFor(blockPos).orElse(null);
        return st != null ? st.photoSha256() : "";
    }

    private boolean landmarkOpen() {
        return viewingLandmarkTab
                && ownerOrAdmin
                && LandmarkOwnerSession.isLandmarkTabVisible(blockPos);
    }

    private boolean landmarkReadOnly() {
        var st = LandmarkOwnerSession.stateFor(blockPos).orElse(null);
        return st == null || st.readOnly();
    }

    private void ensureLandmarkPhotoPreviewLoaded() {
        if (!landmarkOpen()) return;
        String sha = currentLandmarkPhotoSha();
        if (sha.isEmpty() || !landmarkIncludePhoto) {
            releasePreviewTexture();
            return;
        }
        if (sha.equals(loadedPreviewSha) || sha.equals(requestedPreviewSha)) return;
        releasePreviewTexture();
        var st = LandmarkOwnerSession.stateFor(blockPos).orElse(null);
        UUID id = st != null && st.deskId() != null ? st.deskId() : data.getDeskId();
        if (id == null) {
            failedPreviewSha = sha;
            return;
        }
        long token = previewGeneration;
        requestedPreviewSha = sha;
        LandmarkClientPhotos.requestOwnerPreview(
                id,
                sha,
                bytes -> {
                    if (token != previewGeneration
                            || Minecraft.getInstance().screen != this
                            || !landmarkOpen()
                            || !landmarkIncludePhoto
                            || !acceptsLandmark(id)
                            || !sha.equals(currentLandmarkPhotoSha())) return;
                    if (bytes == null || bytes.length == 0) {
                        failedPreviewSha = sha;
                        requestedPreviewSha = "";
                        return;
                    }
                    CompletableFuture.supplyAsync(
                                    () -> {
                                        try {
                                            return LandmarkDeskThumbnail.decode(bytes);
                                        } catch (IOException bad) {
                                            return null;
                                        }
                                    })
                            .thenAccept(
                                    img ->
                                            Minecraft.getInstance()
                                                    .execute(
                                                            () ->
                                                                    uploadLandmarkThumb(
                                                                            token, sha, img)));
                });
    }

    private void uploadLandmarkThumb(long token, String sha, BufferedImage img) {
        if (img == null) {
            if (token == previewGeneration) {
                failedPreviewSha = sha;
                requestedPreviewSha = "";
            }
            return;
        }
        try {
            if (token != previewGeneration
                    || Minecraft.getInstance().screen != this
                    || !landmarkOpen()
                    || !landmarkIncludePhoto
                    || !sha.equals(currentLandmarkPhotoSha())) {
                return;
            }
            int w = img.getWidth();
            int h = img.getHeight();
            NativeImage nativeImg = new NativeImage(NativeImage.Format.RGBA, w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = img.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    nativeImg.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
            releaseThumbTextureOnly();
            landmarkThumbTex = new DynamicTexture(nativeImg);
            Minecraft.getInstance()
                    .getTextureManager()
                    .register(LANDMARK_THUMB_TEX_ID, landmarkThumbTex);
            landmarkThumbTex.setFilter(true, false);
            loadedPreviewSha = sha;
            requestedPreviewSha = "";
            failedPreviewSha = "";
        } finally {
            img.flush();
        }
    }

    private void releaseThumbTextureOnly() {
        if (landmarkThumbTex != null) {
            Minecraft.getInstance().getTextureManager().release(LANDMARK_THUMB_TEX_ID);
            landmarkThumbTex = null;
        }
        loadedPreviewSha = "";
    }

    private void releasePreviewTexture() {
        previewGeneration++;
        requestedPreviewSha = failedPreviewSha = "";
        releaseThumbTextureOnly();
    }

    private void releaseLandmark() {
        releasePreviewTexture();
    }

    private void leaveLandmark() {
        setFocused(null);
        viewingLandmarkTab = false;
        confirmWithdrawPending = false;
        landmarkGuide.dismissWithoutComplete();
        releaseLandmark();
    }

    private void renderLandmarkBookSpread(GuiGraphics g, int mouseX, int mouseY, long now) {
        var stOpt = LandmarkOwnerSession.stateFor(blockPos);
        if (stOpt.isEmpty()) return;
        var st = stOpt.get();
        int leftX = bookLeft + LEFT_PAGE_OFFSET_X;
        int rightX = bookLeft + RIGHT_PAGE_OFFSET_X;
        boolean readOnly = st.readOnly();
        boolean registered = st.registered();
        boolean cameraAvailable = LandmarkCameraClientBridge.isRemoteCameraAvailable();
        boolean full = !registered && st.usedCount() >= st.maxLimit();

        var ctx = currentLandmarkGuideContext();
        landmarkGuide.maybeOffer(ctx.eligible(), now);
        boolean guideActive = !readOnly && !confirmWithdrawPending && landmarkGuide.isActive();
        boolean guideInvite =
                !readOnly
                        && !confirmWithdrawPending
                        && !guideActive
                        && landmarkGuide.isInviteVisible(now);

        // === Left Page: Header, Location/Quota, Form Fields & Compact Guide/Note ===
        g.drawString(
                this.font, "旅人地标登记", leftX + 1, bookTop + 16, GuestbookUiAtlas.INK_TITLE, false);

        if (!readOnly && !confirmWithdrawPending) {
            int hx = leftX + PAGE_W - 14;
            int hy = bookTop + 13;
            boolean hHover = mouseX >= hx && mouseX < hx + 14 && mouseY >= hy && mouseY < hy + 14;
            GuestbookUiAtlas.drawMiniActionBg(g, hx, hy, hHover || guideActive);
            drawCenteredTrimmed(
                    g,
                    "?",
                    hx + 7,
                    hy + 3,
                    12,
                    guideActive ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_TITLE);
            clickZones.add(
                    new ClickZone(
                            "lm_help",
                            hx,
                            hy,
                            14,
                            14,
                            Component.literal("查看地标登记说明"),
                            true,
                            () -> {
                                landmarkGuide.toggleManual(ctx.eligible());
                                playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F);
                            }));
        }

        var level = Minecraft.getInstance().level;
        String where =
                (level == null
                                ? "当前世界"
                                : friendlyDimension(level.dimension().location().toString()))
                        + " · "
                        + blockPos.toShortString();
        String quotaText =
                (registered ? "已登记 " : (readOnly ? "只读 " : "未登记 "))
                        + st.usedCount()
                        + "/"
                        + st.maxLimit();
        int quotaW = this.font.width(quotaText);
        g.drawString(
                this.font,
                trimToWidth(where, Math.max(40, PAGE_W - quotaW - 6)),
                leftX + 1,
                bookTop + 28,
                GuestbookUiAtlas.INK_MUTED,
                false);
        int quotaColor =
                registered
                        ? GuestbookUiAtlas.INK_SUCCESS
                        : (readOnly || full
                                ? GuestbookUiAtlas.INK_WARNING
                                : GuestbookUiAtlas.INK_MUTED);
        g.drawString(
                this.font, quotaText, leftX + PAGE_W - quotaW, bookTop + 28, quotaColor, false);
        GuestbookUiAtlas.drawTitleDivider(
                g, leftX + (PAGE_W - GuestbookUiAtlas.DIVIDER_W) / 2, bookTop + 37);

        drawLandmarkFieldHeader(
                g,
                leftX,
                bookTop + 46,
                "地标名称",
                landmarkTitleField != null ? landmarkTitleField.getValue() : "",
                24);
        drawLandmarkFieldHeader(
                g,
                leftX,
                bookTop + 77,
                "邀约寄语",
                landmarkMessageField != null ? landmarkMessageField.getValue() : "",
                60);
        drawLandmarkFieldHeader(
                g,
                leftX,
                bookTop + 134,
                "附近传石 / 路标",
                landmarkSignField != null ? landmarkSignField.getValue() : "",
                24);

        // Left page compact footer: 3-step guide card / invite strip / quiet status hint
        int footY = bookTop + 166;
        int footH = 44;
        if (guideActive || guideInvite) {
            GuestbookUiAtlas.drawNoteCard(g, leftX, footY, PAGE_W, footH, true);
            List<LandmarkGuideState.Step> steps = LandmarkGuideState.guestbookSteps(ctx);
            int idx = Mth.clamp(landmarkGuide.stepIndex(), 0, steps.size() - 1);
            String title = guideInvite ? "首次登记地标？" : ((idx + 1) + "/3 " + steps.get(idx).title());
            String body = guideInvite ? "左页写寄语，右页拍照选印章再登记。" : steps.get(idx).body();
            g.drawString(
                    this.font,
                    trimToWidth(title, PAGE_W - 22),
                    leftX + 6,
                    footY + 4,
                    GuestbookUiAtlas.INK_TITLE,
                    false);

            int cx = leftX + PAGE_W - 13;
            int cy = footY + 3;
            boolean cHover = mouseX >= cx && mouseX < cx + 10 && mouseY >= cy && mouseY < cy + 10;
            drawCenteredTrimmed(
                    g,
                    "×",
                    cx + 5,
                    cy,
                    10,
                    cHover ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_MUTED);
            clickZones.add(
                    new ClickZone(
                            "lm_guide_close",
                            cx,
                            cy,
                            10,
                            10,
                            null,
                            true,
                            () -> {
                                landmarkGuide.dismissWithoutComplete();
                                playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.95F);
                            }));

            List<FormattedCharSequence> lines =
                    this.font.split(Component.literal(body), PAGE_W - 12);
            for (int i = 0; i < Math.min(2, lines.size()); i++) {
                g.drawString(
                        this.font,
                        lines.get(i),
                        leftX + 6,
                        footY + 14 + i * 9,
                        GuestbookUiAtlas.INK_BODY,
                        false);
            }
            int btnY = footY + footH - 13;
            drawMiniTextLink(
                    g,
                    "lm_guide_skip",
                    leftX + 6,
                    btnY,
                    "跳过",
                    mouseX,
                    mouseY,
                    GuestbookUiAtlas.INK_MUTED,
                    () -> {
                        landmarkGuide.skip();
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.95F);
                    });
            String nextLabel = guideInvite ? "查看指引 ›" : (idx == 2 ? "知道了 ✓" : "下一步 ›");
            int nw = this.font.width(nextLabel);
            drawMiniTextLink(
                    g,
                    "lm_guide_next",
                    leftX + PAGE_W - nw - 6,
                    btnY,
                    nextLabel,
                    mouseX,
                    mouseY,
                    GuestbookUiAtlas.INK_ACCENT,
                    () -> {
                        if (guideInvite) landmarkGuide.openManual(ctx.eligible());
                        else landmarkGuide.nextOrFinish(3);
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.05F);
                    });
        } else {
            String note =
                    readOnly
                            ? "当前档案为只读状态，仅可浏览已有登记。"
                            : (registered
                                    ? "修改后点击「保存地标」同步到手册；撤回不删留言。"
                                    : "照片仅确认后上传；点击「登记为旅人地标」前不会公开。");
            List<FormattedCharSequence> lines =
                    this.font.split(Component.literal(note), PAGE_W - 4);
            for (int i = 0; i < Math.min(3, lines.size()); i++) {
                g.drawString(
                        this.font,
                        lines.get(i),
                        leftX + 2,
                        footY + 6 + i * 10,
                        GuestbookUiAtlas.INK_MUTED,
                        false);
            }
        }

        // === Right Page: 8:5 Photo Frame, Camera/Attach Controls, 6 Stamps & Commit Row ===
        String sha = currentLandmarkPhotoSha();
        boolean hasPhoto = !sha.isEmpty();
        boolean photoLoaded =
                hasPhoto
                        && landmarkIncludePhoto
                        && sha.equals(loadedPreviewSha)
                        && landmarkThumbTex != null;
        boolean photoFailed = hasPhoto && landmarkIncludePhoto && sha.equals(failedPreviewSha);

        g.drawString(
                this.font, "驿站留影", rightX + 1, bookTop + 16, GuestbookUiAtlas.INK_TITLE, false);
        String photoBadge =
                !hasPhoto
                        ? "仅印章"
                        : (!landmarkIncludePhoto
                                ? "已隐藏附图"
                                : (photoLoaded ? "已附图 8:5" : (photoFailed ? "载入失败" : "载入中…")));
        int badgeColor =
                photoLoaded
                        ? GuestbookUiAtlas.INK_SUCCESS
                        : (photoFailed ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_MUTED);
        g.drawString(
                this.font,
                photoBadge,
                rightX + PAGE_W - this.font.width(photoBadge),
                bookTop + 16,
                badgeColor,
                false);

        // Exact 8:5 photo frame (outer mat 144x90, inner photo aperture 136x85 = exact 8:5)
        int matX = rightX + 2;
        int matY = bookTop + 28;
        int matW = 144;
        int matH = 90;
        int px = matX + 4;
        int py = matY + 3;
        int pw = 136;
        int ph = 85;
        GuestbookUiAtlas.drawNoteCard(g, matX, matY, matW, matH, photoLoaded);
        g.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, 0xFFCBB48E);
        if (photoLoaded) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            g.blit(LANDMARK_THUMB_TEX_ID, px, py, pw, ph, 0.0F, 0.0F, 512, 320, 512, 320);
        } else {
            int stampIdx = Math.max(0, LandmarkOwnerSession.STAMPS.indexOf(landmarkStamp));
            g.fill(px, py, px + pw, py + ph, 0xFFF2E6CE);
            int artW = 44;
            int artH = 26;
            int artX = px + (pw - artW) / 2;
            int artY = py + 14;
            g.fill(artX - 1, artY - 1, artX + artW + 1, artY + artH + 1, GuestbookUiAtlas.INK_GOLD);
            g.fill(artX, artY, artX + artW, artY + 15, LANDMARK_STAMP_SKY[stampIdx]);
            g.fill(artX, artY + 15, artX + artW, artY + artH, LANDMARK_STAMP_GROUND[stampIdx]);
            String stampName = LANDMARK_STAMP_LABELS[stampIdx];
            String placeholder =
                    !hasPhoto
                            ? "以「" + stampName + "」印章展示"
                            : (!landmarkIncludePhoto
                                    ? "已切为「" + stampName + "」纯印章"
                                    : (photoFailed ? "照片载入失败，可重拍" : "正在载入实拍预览…"));
            drawCenteredTrimmed(
                    g, placeholder, px + pw / 2, py + 47, pw - 8, GuestbookUiAtlas.INK_BODY);
            if (!readOnly && cameraAvailable && !confirmWithdrawPending) {
                drawCenteredTrimmed(
                        g,
                        hasPhoto ? "点击此处可远程重拍" : "点击此处或下方开启取景",
                        px + pw / 2,
                        py + 60,
                        pw - 8,
                        GuestbookUiAtlas.INK_MUTED);
            }
        }
        if (!readOnly && cameraAvailable && !confirmWithdrawPending) {
            clickZones.add(
                    new ClickZone(
                            "lm_photo_box",
                            matX,
                            matY,
                            matW,
                            matH,
                            Component.literal("开启远程 8:5 取景拍照"),
                            true,
                            this::launchLandmarkCamera));
        }

        // Camera & Attach toggle row (y = bookTop + 122, h = 18)
        int camRowY = bookTop + 122;
        if (hasPhoto) {
            drawAtlasButton(
                    g,
                    "lm_camera",
                    rightX + 2,
                    camRowY,
                    82,
                    18,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    !readOnly && cameraAvailable && !confirmWithdrawPending,
                    Component.literal("远程重拍"),
                    mouseX,
                    mouseY,
                    this::launchLandmarkCamera,
                    cameraAvailable ? null : Component.literal("当前服务器未开启远程取景"));
            drawAtlasButton(
                    g,
                    "lm_attach",
                    rightX + 88,
                    camRowY,
                    58,
                    18,
                    landmarkIncludePhoto
                            ? GuestbookUiAtlas.ButtonVariant.STATUS
                            : GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    !readOnly && !confirmWithdrawPending,
                    Component.literal(landmarkIncludePhoto ? "附图:开" : "附图:关"),
                    mouseX,
                    mouseY,
                    () -> {
                        landmarkIncludePhoto = !landmarkIncludePhoto;
                        persistLandmarkDraft();
                        ensureLandmarkPhotoPreviewLoaded();
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.05F);
                    },
                    Component.literal("切换是否随地标公开实拍附图"));
        } else {
            drawAtlasButton(
                    g,
                    "lm_camera",
                    rightX + 2,
                    camRowY,
                    144,
                    18,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    !readOnly && cameraAvailable && !confirmWithdrawPending,
                    Component.literal(cameraAvailable ? "开启远程取景" : "未开启远程取景"),
                    mouseX,
                    mouseY,
                    this::launchLandmarkCamera,
                    cameraAvailable
                            ? Component.literal("走远找角度拍一张 8:5 地标照（不限距离）")
                            : Component.literal("当前服务器未开启远程取景，可直接选印章登记"));
        }

        // 6 compact theme stamp tiles (y = bookTop + 145, h = 28)
        int stampY = bookTop + 145;
        int slotW = 22;
        int slotH = 28;
        int gap = 2;
        int startX = rightX + 3;
        for (int i = 0;
                i < LandmarkOwnerSession.STAMPS.size() && i < LANDMARK_STAMP_LABELS.length;
                i++) {
            String stampId = LandmarkOwnerSession.STAMPS.get(i);
            String label = LANDMARK_STAMP_LABELS[i];
            int sx = startX + i * (slotW + gap);
            boolean selected = stampId.equals(landmarkStamp);
            boolean hovered =
                    !readOnly
                            && !confirmWithdrawPending
                            && mouseX >= sx
                            && mouseX < sx + slotW
                            && mouseY >= stampY
                            && mouseY < stampY + slotH;
            int border =
                    selected
                            ? GuestbookUiAtlas.INK_ACCENT
                            : (hovered ? GuestbookUiAtlas.INK_GOLD : 0xFFC5AE88);
            int fill = selected ? 0xFFFBF2DC : (hovered ? 0xFFF7ECD4 : 0xFFEFE2C6);
            g.fill(sx, stampY, sx + slotW, stampY + slotH, border);
            g.fill(sx + 1, stampY + 1, sx + slotW - 1, stampY + slotH - 1, fill);
            g.fill(sx + 3, stampY + 3, sx + slotW - 3, stampY + 10, LANDMARK_STAMP_SKY[i]);
            g.fill(sx + 3, stampY + 10, sx + slotW - 3, stampY + 15, LANDMARK_STAMP_GROUND[i]);
            if (selected) {
                g.fill(
                        sx + slotW - 5,
                        stampY + 2,
                        sx + slotW - 2,
                        stampY + 5,
                        GuestbookUiAtlas.INK_ACCENT);
            }
            drawCenteredTrimmed(
                    g,
                    label,
                    sx + slotW / 2,
                    stampY + 17,
                    slotW - 2,
                    selected ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_TITLE);
            if (!readOnly && !confirmWithdrawPending) {
                final String chosen = stampId;
                clickZones.add(
                        new ClickZone(
                                "lm_stamp_" + stampId,
                                sx,
                                stampY,
                                slotW,
                                slotH,
                                Component.literal("风物印章：" + label),
                                true,
                                () -> {
                                    landmarkStamp = chosen;
                                    persistLandmarkDraft();
                                    playUiSound(SoundEvents.BOOK_PUT, 1.15F);
                                }));
            }
        }

        // Bottom commit / withdraw controls (y = bookTop + 186, h = 20)
        int actY = bookTop + 186;
        if (confirmWithdrawPending && registered) {
            drawCenteredTrimmed(
                    g,
                    "确认撤回地标？留言会保留",
                    rightX + PAGE_W / 2,
                    bookTop + 176,
                    PAGE_W,
                    GuestbookUiAtlas.INK_ACCENT);
            drawAtlasButton(
                    g,
                    "lm_withdraw_cancel",
                    rightX + 2,
                    actY,
                    54,
                    20,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    true,
                    Component.literal("取消"),
                    mouseX,
                    mouseY,
                    () -> {
                        confirmWithdrawPending = false;
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.95F);
                    },
                    null);
            drawAtlasButton(
                    g,
                    "lm_withdraw_confirm",
                    rightX + 60,
                    actY,
                    86,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    true,
                    Component.literal("确认撤回"),
                    mouseX,
                    mouseY,
                    () -> {
                        confirmWithdrawPending = false;
                        LandmarkCameraClientBridge.withdrawDeskLandmark(blockPos);
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F);
                    },
                    null);
        } else if (registered) {
            drawAtlasButton(
                    g,
                    "lm_withdraw",
                    rightX + 2,
                    actY,
                    48,
                    20,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    !readOnly,
                    Component.literal("撤回"),
                    mouseX,
                    mouseY,
                    () -> {
                        confirmWithdrawPending = true;
                        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F);
                    },
                    Component.literal("仅从手册撤下地标，不删除来客台留言"));
            drawAtlasButton(
                    g,
                    "lm_save",
                    rightX + 54,
                    actY,
                    92,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    !readOnly,
                    Component.literal("保存地标"),
                    mouseX,
                    mouseY,
                    this::submitLandmarkSave,
                    null);
        } else {
            drawAtlasButton(
                    g,
                    "lm_register",
                    rightX + 2,
                    actY,
                    144,
                    20,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    !readOnly && !full,
                    Component.literal(
                            full ? "名额已满 " + st.usedCount() + "/" + st.maxLimit() : "登记为旅人地标"),
                    mouseX,
                    mouseY,
                    this::submitLandmarkSave,
                    full ? Component.literal("已达个人地标名额上限，可先撤回旧地标") : null);
        }
    }

    private void drawLandmarkFieldHeader(
            GuiGraphics g, int x, int y, String label, String value, int limit) {
        g.drawString(this.font, label, x + 1, y, GuestbookUiAtlas.INK_MUTED, false);
        int count = value == null ? 0 : value.codePointCount(0, value.length());
        String counter = count + "/" + limit;
        int color = count >= limit ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_PLACEHOLDER;
        g.drawString(this.font, counter, x + PAGE_W - this.font.width(counter), y, color, false);
    }

    private void drawMiniTextLink(
            GuiGraphics g,
            String id,
            int x,
            int y,
            String text,
            int mouseX,
            int mouseY,
            int color,
            Runnable onClick) {
        int w = this.font.width(text);
        boolean hover = mouseX >= x - 2 && mouseX < x + w + 2 && mouseY >= y - 1 && mouseY < y + 10;
        g.drawString(this.font, text, x, y, hover ? GuestbookUiAtlas.INK_TITLE : color, false);
        if (hover) {
            g.fill(x, y + 9, x + w, y + 10, GuestbookUiAtlas.INK_GOLD);
        }
        clickZones.add(new ClickZone(id, x - 2, y - 1, w + 4, 11, null, true, onClick));
    }

    private void showLandmarkError(String text) {
        feedbackError = true;
        feedbackColor = GuestbookUiAtlas.INK_TOAST_ERROR;
        feedbackShownAtMs = Util.getMillis();
        feedbackUntilMs = feedbackShownAtMs + TOAST_DURATION_MS;
        feedbackText = Component.literal(text);
    }

    private LandmarkGuideState.GuestbookContext currentLandmarkGuideContext() {
        boolean tabVisible = ownerOrAdmin && LandmarkOwnerSession.isLandmarkTabVisible(blockPos);
        var st = LandmarkOwnerSession.stateFor(blockPos).orElse(null);
        boolean registered = st != null && st.registered();
        boolean readOnly = st != null && st.readOnly();
        boolean remoteAvailable = LandmarkCameraClientBridge.isRemoteCameraAvailable();
        boolean hasPhoto = !currentLandmarkPhotoSha().isEmpty();
        return new LandmarkGuideState.GuestbookContext(
                ownerOrAdmin,
                tabVisible,
                viewingLandmarkTab,
                readOnly,
                remoteAvailable,
                hasPhoto,
                registered);
    }

    private void launchLandmarkCamera() {
        persistLandmarkDraft();
        if (!LandmarkCameraClientBridge.canRequestRemoteCamera(blockPos)) {
            return;
        }
        playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1.1F);
        // Close GuestbookScreen BEFORE requesting ticket so a fast reply never collides with
        // mc.screen != null or gets canceled as an interrupted wait.
        onClose();
        LandmarkCameraClientBridge.requestRemoteCamera(blockPos);
    }

    private void submitLandmarkSave() {
        String title = landmarkTitleField == null ? "" : landmarkTitleField.getValue().trim();
        String msg = landmarkMessageField == null ? "" : landmarkMessageField.getValue().trim();
        String sign = landmarkSignField == null ? "" : landmarkSignField.getValue().trim();
        if (title.isEmpty() || msg.isEmpty()) {
            showLandmarkError("地标名称与邀约寄语不能为空");
            setFocused(title.isEmpty() ? landmarkTitleField : landmarkMessageField);
            return;
        }
        persistLandmarkDraft();
        LandmarkCameraClientBridge.saveDeskLandmark(
                blockPos, title, msg, sign, landmarkStamp, landmarkIncludePhoto);
        playUiSound(SoundEvents.BOOK_PUT, 1.1F);
    }

    private static String friendlyDimension(String dim) {
        if ("minecraft:overworld".equals(dim)) return "主世界";
        if ("minecraft:the_nether".equals(dim)) return "下界";
        if ("minecraft:the_end".equals(dim)) return "末地";
        int colon = dim.indexOf(':');
        return colon >= 0 ? dim.substring(colon + 1) : dim;
    }

    @Override
    public void removed() {
        persistLandmarkDraft();
        landmarkGuide.resetSession();
        releaseLandmark();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        persistLandmarkDraft();
        landmarkGuide.resetSession();
        releaseLandmark();
        ModNetwork.sendToServer(new C2SCloseGuestbookPacket(blockPos));
        super.onClose();
    }

    private void playUiSound(net.minecraft.sounds.SoundEvent sound, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch));
    }

    private record ClickZone(
            String id,
            int x,
            int y,
            int w,
            int h,
            Component tooltip,
            boolean enabled,
            Runnable onClick) {
        boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }
}
