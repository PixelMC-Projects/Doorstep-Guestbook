package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.client.camera.CameraDeskArt.Ink;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Custom parchment-integrated single-line / multi-line handwritten text field.
 *
 * <p>Replaces vanilla black-bordered {@code EditBox} / {@code MultiLineEditBox} with a warm
 * nine-sliced paper surface, optional faint stationery rules, smooth blinking ink caret, warm gold
 * selection highlight, thin golden scrollbar, and complete CJK IME + clipboard + mouse/keyboard
 * editing support.
 */
public final class ParchmentTextField extends AbstractWidget {
    @FunctionalInterface
    public interface ScissorMapper {
        void applyScissor(
                GuiGraphics graphics, int logicalX1, int logicalY1, int logicalX2, int logicalY2);
    }

    private static final int PAD_X = 5;
    private static final int PAD_Y = 5;
    private static final int LINE_HEIGHT = 11;
    private static final int SCROLLBAR_RESERVE = 5;

    private final Font font;
    private final boolean singleLine;
    private final Component placeholder;
    private final TextModel textField;

    private ScissorMapper scissorMapper = (g, x1, y1, x2, y2) -> g.enableScissor(x1, y1, x2, y2);
    private Consumer<String> onValueChanged = value -> {};
    private double scrollY = 0.0;
    private double scrollX = 0.0;
    private boolean draggingText = false;
    private boolean draggingScrollbar = false;
    private long focusBlinkAnchorMs = Util.getMillis();
    private char pendingHighSurrogate = 0;

    public ParchmentTextField(
            Font font,
            int x,
            int y,
            int width,
            int height,
            boolean singleLine,
            Component placeholder,
            Component narrationLabel) {
        super(x, y, width, height, narrationLabel);
        this.font = font;
        this.singleLine = singleLine;
        this.placeholder = placeholder == null ? Component.empty() : placeholder;

        int wrapWidth = singleLine ? 100_000 : Math.max(24, width - PAD_X * 2 - SCROLLBAR_RESERVE);
        this.textField = new TextModel(font, wrapWidth);
        this.textField.setValueListener(
                val -> {
                    ensureCursorVisible();
                    onValueChanged.accept(val);
                });
        this.textField.setCursorListener(
                () -> {
                    focusBlinkAnchorMs = Util.getMillis();
                    ensureCursorVisible();
                });
    }

    public void setScissorMapper(ScissorMapper mapper) {
        this.scissorMapper =
                mapper == null ? (g, x1, y1, x2, y2) -> g.enableScissor(x1, y1, x2, y2) : mapper;
    }

    public void setValueListener(Consumer<String> listener) {
        this.onValueChanged = listener == null ? value -> {} : listener;
    }

    public void setCharacterLimit(int limit) {
        this.textField.setCharacterLimit(Math.max(1, limit));
    }

    public int getCharacterLimit() {
        return this.textField.characterLimit();
    }

    public String getValue() {
        return this.textField.value();
    }

    public void setValue(String value) {
        String clean = sanitizeForMode(value == null ? "" : value);
        this.textField.setValue(clean);
        ensureCursorVisible();
    }

    /** Reuse Minecraft editing, clipboard and narration while the camera uses its own glyph metrics. */
    Ink landmarkInk() {
        TextRange selection = textField.selectedRange();
        return new Ink(
                textField.value(),
                textField.cursor(),
                selection.beginIndex(),
                selection.endIndex(),
                isFocused());
    }

    void setLandmarkLimit(int count) {
        textField.landmarkLimit = count;
    }

    void seekLandmark(int index, boolean selecting) {
        pendingHighSurrogate = 0;
        textField.setSelecting(selecting);
        textField.seekCursor(Whence.ABSOLUTE, index);
        textField.setSelecting(false);
        focusBlinkAnchorMs = Util.getMillis();
    }

    public boolean canScrollVertically() {
        return !singleLine && getMaxScrollY() > 0.0;
    }

    @Override
    public void setFocused(boolean focused) {
        boolean changed = focused != this.isFocused();
        super.setFocused(focused);
        if (changed && focused) {
            this.focusBlinkAnchorMs = Util.getMillis();
            this.pendingHighSurrogate = 0;
        } else if (!focused) {
            this.draggingText = false;
            this.draggingScrollbar = false;
            this.pendingHighSurrogate = 0;
            this.textField.setSelecting(false);
        }
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();

        // Warm 9-slice parchment recessed field (highlights in soft gold when focused)
        GuestbookUiAtlas.drawInputBox(g, x, y, width, height, isFocused());

        int clipX1 = x + PAD_X;
        int clipY1 = y + PAD_Y;
        int clipX2 = x + width - PAD_X - (singleLine ? 0 : SCROLLBAR_RESERVE);
        int clipY2 = y + height - PAD_Y;

        scissorMapper.applyScissor(g, clipX1 - 1, clipY1 - 1, clipX2 + 1, clipY2 + 1);

        if (!singleLine) {
            drawStationeryRules(g, clipX1, clipY1, clipX2, clipY2);
        }

        String value = textField.value();
        if (value.isEmpty()) {
            renderPlaceholder(g, clipX1, clipY1, Math.max(12, clipX2 - clipX1));
        }

        if (singleLine) {
            renderSingleLineContent(g, clipX1, clipY1, clipY2, value);
        } else {
            renderMultiLineContent(g, clipX1, clipY1, clipY2, value);
        }

        g.disableScissor();

        if (!singleLine && getMaxScrollY() > 0.0) {
            renderScrollbar(g);
        }
    }

    private void drawStationeryRules(
            GuiGraphics g, int clipX1, int clipY1, int clipX2, int clipY2) {
        int scrollOffset = (int) Math.floor(scrollY) % LINE_HEIGHT;
        int firstRuleY = clipY1 + 10 - scrollOffset;
        for (int ry = firstRuleY; ry <= clipY2; ry += LINE_HEIGHT) {
            if (ry >= clipY1) {
                g.fill(clipX1, ry, clipX2, ry + 1, GuestbookUiAtlas.PAPER_RULE_LINE);
            }
        }
    }

    private void renderPlaceholder(GuiGraphics g, int x, int y, int maxW) {
        int color = isFocused() ? 0xB89E896E : GuestbookUiAtlas.INK_PLACEHOLDER;
        if (singleLine) {
            int drawY = getY() + (height - font.lineHeight) / 2;
            String trimmed = font.plainSubstrByWidth(placeholder.getString(), maxW);
            g.drawString(font, trimmed, x, drawY, color, false);
        } else {
            List<FormattedCharSequence> lines = font.split(placeholder, maxW);
            int maxLines = Math.max(1, (height - PAD_Y * 2) / LINE_HEIGHT);
            int count = Math.min(lines.size(), maxLines);
            for (int i = 0; i < count; i++) {
                g.drawString(font, lines.get(i), x, y + i * LINE_HEIGHT, color, false);
            }
        }
    }

    private void renderSingleLineContent(
            GuiGraphics g, int clipX1, int clipY1, int clipY2, String value) {
        int textY = getY() + (height - font.lineHeight) / 2;
        int drawX = clipX1 - (int) Math.round(scrollX);

        if (textField.hasSelection()) {
            TextRange sel = textField.selectedRange();
            int b = Mth.clamp(sel.beginIndex(), 0, value.length());
            int e = Mth.clamp(sel.endIndex(), 0, value.length());
            int sx1 = drawX + font.width(value.substring(0, b));
            int sx2 = drawX + font.width(value.substring(0, e));
            g.fill(sx1, textY - 1, sx2, textY + font.lineHeight, GuestbookUiAtlas.SELECTION_FILL);
        }

        if (!value.isEmpty()) {
            g.drawString(font, value, drawX, textY, GuestbookUiAtlas.INK_BODY, false);
        }

        if (isFocused() && isCaretVisible()) {
            int cursorIdx = Mth.clamp(textField.cursor(), 0, value.length());
            int cx = drawX + font.width(value.substring(0, cursorIdx));
            g.fill(cx, textY - 1, cx + 1, textY + font.lineHeight, GuestbookUiAtlas.INK_TITLE);
        }
    }

    private void renderMultiLineContent(
            GuiGraphics g, int clipX1, int clipY1, int clipY2, String value) {
        int cursorIdx = Mth.clamp(textField.cursor(), 0, value.length());
        boolean hasSelection = textField.hasSelection();
        TextRange sel = textField.selectedRange();

        int lineIndex = 0;
        int caretX = clipX1;
        int caretY = clipY1 - (int) Math.round(scrollY);
        boolean caretLocated = false;

        for (TextRange lineView : textField.lineRanges()) {
            int lineY = clipY1 + lineIndex * LINE_HEIGHT - (int) Math.round(scrollY);
            int b = Mth.clamp(lineView.beginIndex(), 0, value.length());
            int e = Mth.clamp(lineView.endIndex(), b, value.length());
            String lineText = value.substring(b, e);

            boolean lineVisible = lineY + LINE_HEIGHT >= clipY1 - 2 && lineY <= clipY2 + 2;

            if (hasSelection && lineVisible) {
                int selStart = Math.max(b, sel.beginIndex());
                int selEnd = Math.min(e, sel.endIndex());
                if (selEnd > selStart) {
                    int sx1 = clipX1 + font.width(value.substring(b, selStart));
                    int sx2 = clipX1 + font.width(value.substring(b, selEnd));
                    g.fill(
                            sx1,
                            lineY - 1,
                            sx2,
                            lineY + font.lineHeight,
                            GuestbookUiAtlas.SELECTION_FILL);
                }
            }

            if (lineVisible && !lineText.isEmpty()) {
                g.drawString(font, lineText, clipX1, lineY, GuestbookUiAtlas.INK_BODY, false);
            }

            if (!caretLocated && cursorIdx >= b && cursorIdx <= e) {
                // Handle boundary where cursor sits at start of next wrapped line
                boolean isLastLine = lineIndex == textField.getLineCount() - 1;
                if (cursorIdx < e
                        || isLastLine
                        || (e < value.length() && value.charAt(e) == '\n')) {
                    caretX = clipX1 + font.width(value.substring(b, cursorIdx));
                    caretY = lineY;
                    caretLocated = true;
                }
            }

            lineIndex++;
        }

        if (isFocused() && isCaretVisible()) {
            g.fill(
                    caretX,
                    caretY - 1,
                    caretX + 1,
                    caretY + font.lineHeight,
                    GuestbookUiAtlas.INK_TITLE);
        }
    }

    private void renderScrollbar(GuiGraphics g) {
        int trackX = getX() + width - 5;
        int trackY = getY() + PAD_Y;
        int trackH = Math.max(8, height - PAD_Y * 2);
        int contentH = Math.max(trackH, textField.getLineCount() * LINE_HEIGHT);
        int thumbH = Math.max(12, Math.round(trackH * (trackH / (float) contentH)));
        double maxScroll = getMaxScrollY();
        int thumbY =
                trackY
                        + (maxScroll <= 0.0
                                ? 0
                                : (int) Math.round((scrollY / maxScroll) * (trackH - thumbH)));

        g.fill(trackX, trackY, trackX + 2, trackY + trackH, 0x268A704C);
        g.fill(
                trackX,
                thumbY,
                trackX + 2,
                thumbY + thumbH,
                draggingScrollbar || isFocused() ? 0xD0C49334 : 0x99A88652);
    }

    private boolean isCaretVisible() {
        long elapsed = Util.getMillis() - focusBlinkAnchorMs;
        return (elapsed / 530L) % 2L == 0L;
    }

    private double getMaxScrollY() {
        if (singleLine) {
            return 0.0;
        }
        int visibleH = Math.max(LINE_HEIGHT, height - PAD_Y * 2);
        int contentH = Math.max(1, textField.getLineCount()) * LINE_HEIGHT;
        return Math.max(0.0, contentH - visibleH);
    }

    private void ensureCursorVisible() {
        if (singleLine) {
            String value = textField.value();
            int cursorIdx = Mth.clamp(textField.cursor(), 0, value.length());
            int cursorPx = font.width(value.substring(0, cursorIdx));
            int innerW = Math.max(12, width - PAD_X * 2);
            if (cursorPx - scrollX > innerW - 4) {
                scrollX = cursorPx - innerW + 8;
            } else if (cursorPx - scrollX < 0) {
                scrollX = Math.max(0, cursorPx - 8);
            }
            int totalW = font.width(value);
            scrollX = Mth.clamp(scrollX, 0.0, Math.max(0.0, totalW - innerW + 4));
            return;
        }

        int cursorLine = textField.getLineAtCursor();
        int lineTop = cursorLine * LINE_HEIGHT;
        int lineBottom = lineTop + LINE_HEIGHT;
        int visibleH = Math.max(LINE_HEIGHT, height - PAD_Y * 2);
        if (lineTop < scrollY) {
            scrollY = lineTop;
        } else if (lineBottom > scrollY + visibleH) {
            scrollY = lineBottom - visibleH;
        }
        scrollY = Mth.clamp(scrollY, 0.0, getMaxScrollY());
    }

    private boolean isOverScrollbar(double mouseX, double mouseY) {
        if (singleLine || getMaxScrollY() <= 0.0) {
            return false;
        }
        return mouseX >= getX() + width - 7
                && mouseX <= getX() + width
                && mouseY >= getY() + PAD_Y
                && mouseY <= getY() + height - PAD_Y;
    }

    private void seekCursorToMouse(double mouseX, double mouseY) {
        if (singleLine) {
            double relX = mouseX - (getX() + PAD_X) + scrollX;
            textField.seekCursorToPoint(Math.max(0.0, relX), 0.0);
        } else {
            double relX = Math.max(0.0, mouseX - (getX() + PAD_X));
            double relY = Math.max(0.0, mouseY - (getY() + PAD_Y) + scrollY);
            int lineIdx =
                    Mth.clamp(
                            (int) Math.floor(relY / LINE_HEIGHT),
                            0,
                            Math.max(0, textField.getLineCount() - 1));
            double mappedY = lineIdx * (double) font.lineHeight + font.lineHeight * 0.5;
            textField.seekCursorToPoint(relX, mappedY);
        }
        focusBlinkAnchorMs = Util.getMillis();
        ensureCursorVisible();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!visible || !active || button != 0) {
            return false;
        }
        if (!isMouseOver(mouseX, mouseY)) {
            return false;
        }
        if (isOverScrollbar(mouseX, mouseY)) {
            draggingScrollbar = true;
            updateScrollFromThumbMouse(mouseY);
            return true;
        }
        draggingText = true;
        textField.setSelecting(Screen.hasShiftDown());
        seekCursorToMouse(mouseX, mouseY);
        return true;
    }

    @Override
    public boolean mouseDragged(
            double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!visible || !active || button != 0) {
            return false;
        }
        if (draggingScrollbar) {
            updateScrollFromThumbMouse(mouseY);
            return true;
        }
        if (draggingText) {
            textField.setSelecting(true);
            seekCursorToMouse(mouseX, mouseY);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            boolean wasDragging = draggingText || draggingScrollbar;
            draggingText = false;
            draggingScrollbar = false;
            textField.setSelecting(false);
            if (wasDragging) {
                return true;
            }
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!visible || !active || singleLine || !isMouseOver(mouseX, mouseY)) {
            return false;
        }
        double maxScroll = getMaxScrollY();
        if (maxScroll <= 0.0) {
            return false;
        }
        scrollY = Mth.clamp(scrollY - delta * LINE_HEIGHT, 0.0, maxScroll);
        return true;
    }

    private void updateScrollFromThumbMouse(double mouseY) {
        int trackY = getY() + PAD_Y;
        int trackH = Math.max(8, height - PAD_Y * 2);
        double ratio = Mth.clamp((mouseY - trackY) / (double) trackH, 0.0, 1.0);
        scrollY = ratio * getMaxScrollY();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!visible || !active || !isFocused()) {
            return false;
        }
        this.pendingHighSurrogate = 0;

        if (singleLine && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            return false;
        }

        if (Screen.isPaste(keyCode)) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null && !clip.isEmpty()) {
                textField.insertText(sanitizeForMode(clip));
            }
            focusBlinkAnchorMs = Util.getMillis();
            ensureCursorVisible();
            return true;
        }

        boolean handled = textField.keyPressed(keyCode);
        if (handled) {
            focusBlinkAnchorMs = Util.getMillis();
            ensureCursorVisible();
        }
        return handled;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (!visible || !active || !isFocused()) {
            return false;
        }
        if (Character.isHighSurrogate(codePoint)) {
            pendingHighSurrogate = codePoint;
            return true;
        }
        if (Character.isLowSurrogate(codePoint)) {
            if (pendingHighSurrogate != 0) {
                String pair = new String(new char[] {pendingHighSurrogate, codePoint});
                pendingHighSurrogate = 0;
                textField.insertText(pair);
                focusBlinkAnchorMs = Util.getMillis();
                ensureCursorVisible();
                return true;
            }
            return false;
        }
        pendingHighSurrogate = 0;
        if (SharedConstants.isAllowedChatCharacter(codePoint)) {
            textField.insertText(Character.toString(codePoint));
            focusBlinkAnchorMs = Util.getMillis();
            ensureCursorVisible();
            return true;
        }
        return false;
    }

    private String sanitizeForMode(String raw) {
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\u00A7') {
                continue;
            }
            if (c == '\n') {
                out.append(singleLine ? ' ' : '\n');
            } else if (c == '\t') {
                out.append(' ');
            } else if (Character.isHighSurrogate(c) && i + 1 < normalized.length()) {
                char next = normalized.charAt(i + 1);
                if (Character.isLowSurrogate(next)) {
                    out.append(c).append(next);
                    i++;
                }
            } else if (SharedConstants.isAllowedChatCharacter(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narration) {
        narration.add(
                NarratedElementType.TITLE,
                Component.translatable("gui.narrate.editBox", getMessage(), getValue()));
    }

    private record TextRange(int beginIndex, int endIndex) {}

    /**
     * Subclass bridge exposing {@link MultilineTextField}'s package/protected {@code StringView}
     * line and selection spans cleanly without reflection.
     */
    private static final class TextModel extends MultilineTextField {
        private int landmarkLimit;

        @Override
        public void setValue(String text) {
            super.setValue(
                    landmarkLimit == 0 ? text : Ink.fitInsertion("", 0, 0, text, landmarkLimit));
        }

        @Override
        public void insertText(String text) {
            if (landmarkLimit > 0 && !text.isEmpty()) {
                var selection = selectedRange();
                text =
                        Ink.fitInsertion(
                                value(),
                                selection.beginIndex(),
                                selection.endIndex(),
                                text,
                                landmarkLimit);
                if (text.isEmpty()) return;
            }
            super.insertText(text);
        }

        @Override
        public void deleteText(int amount) {
            if (landmarkLimit > 0 && !hasSelection())
                amount = Ink.stop(value(), cursor(), cursor() + amount) - cursor();
            super.deleteText(amount);
        }

        @Override
        public void seekCursor(Whence whence, int amount) {
            if (landmarkLimit == 0) {
                super.seekCursor(whence, amount);
                return;
            }
            int target =
                    switch (whence) {
                        case ABSOLUTE -> amount;
                        case RELATIVE -> cursor() + amount;
                        case END -> value().length() + amount;
                    };
            super.seekCursor(Whence.ABSOLUTE, Ink.stop(value(), cursor(), target));
        }

        TextModel(Font font, int width) {
            super(font, width);
        }

        TextRange selectedRange() {
            StringView view = getSelected();
            return new TextRange(view.beginIndex(), view.endIndex());
        }

        List<TextRange> lineRanges() {
            List<TextRange> ranges = new ArrayList<>();
            for (StringView view : iterateLines()) {
                ranges.add(new TextRange(view.beginIndex(), view.endIndex()));
            }
            return ranges;
        }
    }
}
