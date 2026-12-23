package net.minecraft.client.gui.components;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.context.ParsedArgument;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec2;
import org.jspecify.annotations.Nullable;

public class CommandSuggestions implements Renderable {
   private static final Pattern WHITESPACE_PATTERN = Pattern.compile("(\\s+)");
   private static final Style UNPARSED_STYLE = Style.EMPTY.withColor(ChatFormatting.RED);
   private static final Style LITERAL_STYLE = Style.EMPTY.withColor(ChatFormatting.GRAY);
   public static final Style USAGE_FORMAT = Style.EMPTY.withColor(ChatFormatting.GRAY);
   private static final List<Style> ARGUMENT_STYLES = Stream.of(
         ChatFormatting.AQUA, ChatFormatting.YELLOW, ChatFormatting.GREEN, ChatFormatting.LIGHT_PURPLE, ChatFormatting.GOLD
      )
      .map(Style.EMPTY::withColor)
      .collect(ImmutableList.toImmutableList());
   public static final int LINE_HEIGHT = 12;
   public static final int USAGE_OFFSET_FROM_BOTTOM = 27;
   private static final Component COMMANDS_NOT_ALLOWED_TEXT = Component.translatable("chat_screen.commands_not_allowed").withStyle(ChatFormatting.RED);
   private static final Component MESSAGES_NOT_ALLOWED_TEXT = Component.translatable("chat_screen.messages_not_allowed").withStyle(ChatFormatting.RED);
   private final Minecraft minecraft;
   private final Screen screen;
   private final EditBox input;
   private final Font font;
   private final boolean commandsOnly;
   private final boolean onlyShowIfCursorPastError;
   private final int lineStartOffset;
   private final int suggestionLineLimit;
   private final boolean anchorToBottom;
   private final int fillColor;
   private final List<FormattedCharSequence> commandUsage = new ArrayList<>();
   private int commandUsagePosition;
   private int commandUsageWidth;
   private SuggestionBox.@Nullable Result currentParse;
   private @Nullable CompletableFuture<Suggestions> pendingSuggestions;
   private CommandSuggestions.@Nullable SuggestionsList suggestions;
   private boolean currentParseIsCommand;
   private boolean currentParseIsMessage;
   private boolean allowSuggestions;
   private boolean keepSuggestions;
   private boolean allowHiding = true;
   private boolean messagesAllowed = true;
   private boolean commandsAllowed = true;
   private int suggestionRequestVersion;
   private int pendingSuggestionVersion = -1;
   private int appliedSuggestionVersion = -1;
   private SuggestionBox.@Nullable Result pendingSuggestionParse;
   private @Nullable String pendingCommand;
   private int pendingCommandCursor;
   private long pendingCommandNotBefore;

   public CommandSuggestions(
      final Minecraft minecraft,
      final Screen screen,
      final EditBox input,
      final Font font,
      final boolean commandsOnly,
      final boolean onlyShowIfCursorPastError,
      final int lineStartOffset,
      final int suggestionLineLimit,
      final boolean anchorToBottom,
      final int fillColor
   ) {
      this.minecraft = minecraft;
      this.screen = screen;
      this.input = input;
      this.font = font;
      this.commandsOnly = commandsOnly;
      this.onlyShowIfCursorPastError = onlyShowIfCursorPastError;
      this.lineStartOffset = lineStartOffset;
      this.suggestionLineLimit = suggestionLineLimit;
      this.anchorToBottom = anchorToBottom;
      this.fillColor = fillColor;
      input.addFormatter(this::formatChat);
   }

   public void setAllowSuggestions(final boolean allowSuggestions) {
      this.allowSuggestions = allowSuggestions;
      if (!allowSuggestions) {
         this.suggestions = null;
      }
   }

   public void setAllowHiding(final boolean allowHiding) {
      this.allowHiding = allowHiding;
   }

   public void setRestrictions(final boolean messagesAllowed, final boolean commandsAllowed) {
      this.messagesAllowed = messagesAllowed;
      this.commandsAllowed = commandsAllowed;
   }

   public boolean keyPressed(final KeyEvent event) {
      boolean isVisible = this.suggestions != null;
      if (isVisible && this.suggestions.keyPressed(event)) {
         return true;
      }

      if (this.screen.getFocused() != this.input || !event.isCycleFocus() || this.allowHiding && !isVisible) {
         return false;
      }

      this.showSuggestions(true);
      return true;
   }

   public boolean mouseScrolled(final double scroll) {
      return this.suggestions != null && this.suggestions.mouseScrolled(Math.clamp(scroll, -1.0, 1.0));
   }

   public boolean mouseClicked(final MouseButtonEvent event) {
      return this.suggestions != null && this.suggestions.mouseClicked(event);
   }

   public void showSuggestions(final boolean immediateNarration) {
      if (this.pendingSuggestions != null && this.pendingSuggestions.isDone()) {
         Suggestions suggestions;
         try {
            suggestions = this.pendingSuggestions.join();
         } catch (RuntimeException ignored) {
            this.clearPendingSuggestions();
            return;
         }
         if (!suggestions.isEmpty()) {
            int maxSuggestionWidth = 0;

            for (Suggestion suggestion : suggestions.getList()) {
               maxSuggestionWidth = Math.max(maxSuggestionWidth, this.font.width(suggestion.getText()));
            }

            int x = this.getScreenX(suggestions.getRange().getStart(), maxSuggestionWidth);
            int y = this.anchorToBottom ? this.screen.height - 12 : 72;
            this.suggestions = new CommandSuggestions.SuggestionsList(x, y, maxSuggestionWidth, this.sortSuggestions(suggestions), immediateNarration);
         }
      }
   }

   private int getScreenX(final int startPos, final int maxWidth) {
      return Math.clamp(this.input.getScreenX(startPos), 0, Math.max(this.input.getScreenX(0) + this.input.getInnerWidth() - maxWidth, 0));
   }

   public boolean isVisible() {
      return this.suggestions != null;
   }

   public Component getUsageNarration() {
      if (this.suggestions != null && this.suggestions.tabCycles) {
         return this.allowHiding
            ? Component.translatable("narration.suggestion.usage.cycle.hidable")
            : Component.translatable("narration.suggestion.usage.cycle.fixed");
      } else {
         return this.allowHiding
            ? Component.translatable("narration.suggestion.usage.fill.hidable")
            : Component.translatable("narration.suggestion.usage.fill.fixed");
      }
   }

   public void hide() {
      this.suggestions = null;
   }

   private List<Suggestion> sortSuggestions(final Suggestions suggestions) {
      String partialCommand = this.input.getValue().substring(0, this.input.getCursorPosition());
      int lastWordIndex = getLastWordIndex(partialCommand);
      String lastWord = partialCommand.substring(lastWordIndex).toLowerCase(Locale.ROOT);
      List<Suggestion> suggestionList = new ArrayList<>();
      List<Suggestion> partial = new ArrayList<>();

      for (Suggestion suggestion : suggestions.getList()) {
         if (!suggestion.getText().startsWith(lastWord) && !suggestion.getText().startsWith("minecraft:" + lastWord)) {
            partial.add(suggestion);
         } else {
            suggestionList.add(suggestion);
         }
      }

      suggestionList.addAll(partial);
      return suggestionList;
   }

   public void updateCommandInfo() {
      int requestVersion = ++this.suggestionRequestVersion;
      String command = this.input.getValue();
      if (this.currentParse != null && !this.currentParse.parseResults().getReader().getString().equals(command)) {
         this.currentParse = null;
         this.currentParseIsCommand = false;
         this.currentParseIsMessage = false;
      }

      if (!this.keepSuggestions) {
         this.input.setSuggestion(null);
         this.suggestions = null;
      }

      this.commandUsage.clear();
      StringReader reader = new StringReader(command);
      boolean startsWithSlash = reader.canRead() && reader.peek() == '/';
      if (startsWithSlash) {
         reader.skip();
      }

      boolean isCommand = this.commandsOnly || startsWithSlash;
      int cursorPosition = this.input.getCursorPosition();
      if (isCommand) {
         // Brigadier registry completion is synchronous in the browser build. Running it
         // for every key event lets incomplete registry prefixes repeatedly replace shared
         // suggestion state in the same frame. Parse only the latest text after a short
         // render-frame debounce; autocomplete still appears promptly once typing pauses.
         this.currentParse = null;
         this.currentParseIsCommand = false;
         this.currentParseIsMessage = false;
         this.pendingSuggestions = null;
         this.pendingSuggestionParse = null;
         this.pendingCommand = command;
         this.pendingCommandCursor = cursorPosition;
         this.pendingCommandNotBefore = Util.getMillis() + 250L;
         this.pendingSuggestionVersion = requestVersion;
         this.appliedSuggestionVersion = -1;
      } else if (!command.isBlank()) {
         this.currentParseIsMessage = true;
         this.pendingCommand = null;
         this.pendingSuggestionParse = null;
         this.pendingSuggestionVersion = requestVersion;
         this.appliedSuggestionVersion = requestVersion;
         String partialCommand = command.substring(0, cursorPosition);
         int lastWord = getLastWordIndex(partialCommand);
         Collection<String> nonCommandSuggestions = this.minecraft.player.connection.getSuggestionsProvider().customTabSuggestions();
         this.pendingSuggestions = SuggestionContext.suggest(nonCommandSuggestions, new SuggestionsBuilder(partialCommand, lastWord));
         if (this.currentParseIsMessage && !this.messagesAllowed) {
            this.commandUsage.add(MESSAGES_NOT_ALLOWED_TEXT.getVisualOrderText());
         }

         this.recomputeUsageBoxWidth();
         this.commandUsagePosition = 0;
      } else {
         this.pendingSuggestions = null;
         this.pendingCommand = null;
         this.pendingSuggestionParse = null;
         this.pendingSuggestionVersion = requestVersion;
         this.appliedSuggestionVersion = requestVersion;
      }
   }

   private void pollPendingSuggestions() {
      int requestVersion = this.pendingSuggestionVersion;
      String requestedCommand = this.pendingCommand;
      ClientPacketListener connection = this.minecraft.getConnection();
      if (connection == null || this.minecraft.gui.screen() != this.screen) {
         this.close();
         return;
      }

      if (requestedCommand != null
         && this.suggestionRequestVersion == requestVersion
         && requestedCommand.equals(this.input.getValue())) {
         if (Util.getMillis() < this.pendingCommandNotBefore) {
            return;
         }

         StringReader reader = new StringReader(requestedCommand);
         if (reader.canRead() && reader.peek() == '/') {
            reader.skip();
         }

         SuggestionBox suggestionBox = connection.commandSuggestions();
         SuggestionBox.Result requestedParse = suggestionBox.parse(reader, connection.getSuggestionsProvider());
         this.currentParse = requestedParse;
         this.currentParseIsCommand = true;
         this.currentParseIsMessage = requestedParse.hasMessageArguments();
         this.pendingSuggestionParse = requestedParse;
         this.pendingCommand = null;
         int parseStart = this.onlyShowIfCursorPastError ? reader.getCursor() : 1;
         if (this.pendingCommandCursor >= parseStart && (this.suggestions == null || !this.keepSuggestions)) {
            this.pendingSuggestions = requestedParse.computeSuggestions(this.pendingCommandCursor);
         } else {
            this.pendingSuggestions = null;
            this.appliedSuggestionVersion = requestVersion;
         }
      }

      CompletableFuture<Suggestions> requestedSuggestions = this.pendingSuggestions;
      SuggestionBox.Result requestedParse = this.pendingSuggestionParse;
      if (requestedSuggestions != null
         && requestedParse != null
         && requestedSuggestions.isDone()
         && this.appliedSuggestionVersion != requestVersion
         && this.suggestionRequestVersion == requestVersion
         && this.currentParse == requestedParse) {
         this.appliedSuggestionVersion = requestVersion;
         try {
            Suggestions suggestionResult = requestedSuggestions.join();
            if (suggestionResult != null) {
               this.updateUsageInfo(requestedParse.parseResults(), suggestionResult);
            }
         } catch (RuntimeException ignored) {
            // The command tree may be replaced while disconnecting or changing worlds.
            // A stale completion is UI-only and must never take down the game loop.
            this.clearPendingSuggestions();
         }
      }
   }

   private void clearPendingSuggestions() {
      this.pendingCommand = null;
      this.pendingSuggestionParse = null;
      this.pendingSuggestions = null;
      this.currentParse = null;
      this.currentParseIsCommand = false;
      this.currentParseIsMessage = false;
      this.appliedSuggestionVersion = this.suggestionRequestVersion;
   }

   /**
    * Invalidate every completion owned by this screen before the screen and its
    * edit box leave the GUI. TeaVM can resume a completed Brigadier future on a
    * later browser turn; retaining the visible list or parse across that boundary
    * let the callback dereference the removed chat screen.
    */
   public void close() {
      ++this.suggestionRequestVersion;
      CompletableFuture<Suggestions> pending = this.pendingSuggestions;
      if (pending != null && !pending.isDone()) {
         pending.cancel(false);
      }

      this.pendingSuggestions = null;
      this.pendingSuggestionParse = null;
      this.pendingCommand = null;
      this.pendingSuggestionVersion = this.suggestionRequestVersion;
      this.appliedSuggestionVersion = this.suggestionRequestVersion;
      this.currentParse = null;
      this.currentParseIsCommand = false;
      this.currentParseIsMessage = false;
      this.suggestions = null;
      this.commandUsage.clear();
      this.input.setSuggestion(null);
   }
   private static int getLastWordIndex(final String text) {
      if (Strings.isNullOrEmpty(text)) {
         return 0;
      }

      int result = 0;
      Matcher matcher = WHITESPACE_PATTERN.matcher(text);

      while (matcher.find()) {
         result = matcher.end();
      }

      return result;
   }

   private static FormattedCharSequence getExceptionMessage(final CommandSyntaxException e) {
      Component message = ComponentUtils.fromMessage(e.getRawMessage());
      String context = e.getContext();
      return context == null
         ? message.getVisualOrderText()
         : Component.translatable("command.context.parse_error", message, e.getCursor(), context).getVisualOrderText();
   }

   private void updateUsageInfo(final ParseResults<? extends SuggestionContext> currentParse, final Suggestions suggestions) {
      boolean trailingCharacters = false;
      if (this.input.getCursorPosition() == this.input.getValue().length()) {
         if (suggestions.isEmpty() && !currentParse.getExceptions().isEmpty()) {
            int literals = 0;

            for (Entry<? extends CommandNode<?>, CommandSyntaxException> entry : currentParse.getExceptions().entrySet()) {
               CommandSyntaxException exception = entry.getValue();
               if (exception.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.literalIncorrect()) {
                  literals++;
               } else {
                  this.commandUsage.add(getExceptionMessage(exception));
               }
            }

            if (literals > 0) {
               this.commandUsage
                  .add(getExceptionMessage(CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().createWithContext(currentParse.getReader())));
            }
         } else if (currentParse.getReader().canRead()) {
            trailingCharacters = true;
         }
      }

      com.mojang.brigadier.context.SuggestionContext<? extends SuggestionContext> suggestionContextAtCursor = currentParse.getContext()
         .findSuggestionContext(this.input.getCursorPosition());
      if (this.commandUsage.isEmpty()) {
         List<FormattedCharSequence> usageEntries = this.fillNodeUsage(suggestionContextAtCursor, USAGE_FORMAT);
         if (usageEntries.isEmpty() && trailingCharacters) {
            this.commandUsage.add(getExceptionMessage(Commands.getParseException(currentParse)));
         }

         this.commandUsage.addAll(usageEntries);
      }

      if (this.currentParseIsCommand && !this.commandsAllowed) {
         this.commandUsage.add(COMMANDS_NOT_ALLOWED_TEXT.getVisualOrderText());
      }

      if (this.currentParseIsMessage && !this.messagesAllowed) {
         this.commandUsage.add(MESSAGES_NOT_ALLOWED_TEXT.getVisualOrderText());
      }

      this.recomputeUsageBoxWidth();
      if (!this.commandUsage.isEmpty()) {
         this.commandUsagePosition = this.getScreenX(suggestionContextAtCursor.startPos, this.commandUsageWidth);
      } else {
         this.commandUsagePosition = 0;
      }

      this.suggestions = null;
      if (this.allowSuggestions && this.minecraft.options.autoSuggestions().get()) {
         this.showSuggestions(false);
      }
   }

   private List<FormattedCharSequence> fillNodeUsage(
      final com.mojang.brigadier.context.SuggestionContext<? extends SuggestionContext> suggestionContext, final Style usageFormat
   ) {
      Map<? extends CommandNode<?>, String> usage = this.minecraft
         .player
         .connection
         .commandSuggestions()
         .getSmartUsage(suggestionContext.parent, this.minecraft.player.connection.getSuggestionsProvider());
      List<FormattedCharSequence> lines = new ArrayList<>();

      for (Entry<? extends CommandNode<?>, String> entry : usage.entrySet()) {
         if (!(entry.getKey() instanceof LiteralCommandNode)) {
            lines.add(FormattedCharSequence.forward(entry.getValue(), usageFormat));
         }
      }

      return lines;
   }

   private void recomputeUsageBoxWidth() {
      int longest = 0;

      for (FormattedCharSequence entry : this.commandUsage) {
         longest = Math.max(longest, this.font.width(entry));
      }

      this.commandUsageWidth = longest;
   }

   private @Nullable FormattedCharSequence formatChat(final String text, final int offset) {
      return this.currentParse != null ? formatText(this.currentParse.parseResults(), text, offset) : null;
   }

   private static @Nullable String calculateSuggestionSuffix(final String contents, final String suggestion) {
      return suggestion.startsWith(contents) ? suggestion.substring(contents.length()) : null;
   }

   private static FormattedCharSequence formatText(final ParseResults<?> currentParse, final String text, final int offset) {
      List<FormattedCharSequence> parts = new ArrayList<>();
      int unformattedStart = 0;
      int nextColor = -1;
      CommandContextBuilder<?> context = currentParse.getContext().getLastChild();

      for (ParsedArgument<?, ?> argument : context.getArguments().values()) {
         if (++nextColor >= ARGUMENT_STYLES.size()) {
            nextColor = 0;
         }

         int start = Math.max(argument.getRange().getStart() - offset, 0);
         if (start >= text.length()) {
            break;
         }

         int end = Math.min(argument.getRange().getEnd() - offset, text.length());
         if (end > 0) {
            parts.add(FormattedCharSequence.forward(text.substring(unformattedStart, start), LITERAL_STYLE));
            parts.add(FormattedCharSequence.forward(text.substring(start, end), ARGUMENT_STYLES.get(nextColor)));
            unformattedStart = end;
         }
      }

      if (currentParse.getReader().canRead()) {
         int start = Math.max(currentParse.getReader().getCursor() - offset, 0);
         if (start < text.length()) {
            int end = Math.min(start + currentParse.getReader().getRemainingLength(), text.length());
            parts.add(FormattedCharSequence.forward(text.substring(unformattedStart, start), LITERAL_STYLE));
            parts.add(FormattedCharSequence.forward(text.substring(start, end), UNPARSED_STYLE));
            unformattedStart = end;
         }
      }

      parts.add(FormattedCharSequence.forward(text.substring(unformattedStart), LITERAL_STYLE));
      return FormattedCharSequence.composite(parts);
   }

   @Override
   public void extractRenderState(final GuiGraphicsExtractor graphics) {
      this.pollPendingSuggestions();
      if (!this.extractSuggestions(graphics)) {
         this.extractUsage(graphics);
      }
   }

   public boolean extractSuggestions(final GuiGraphicsExtractor graphics) {
      if (this.suggestions != null) {
         this.suggestions.extractRenderState(graphics);
         return true;
      } else {
         return false;
      }
   }

   public void extractUsage(final GuiGraphicsExtractor graphics) {
      int y = 0;

      for (FormattedCharSequence line : this.commandUsage) {
         int lineY = this.anchorToBottom ? this.screen.height - 27 - 12 * y : 72 + 12 * y;
         graphics.fill(this.commandUsagePosition - 1, lineY, this.commandUsagePosition + this.commandUsageWidth + 1, lineY + 12, this.fillColor);
         graphics.text(this.font, line, this.commandUsagePosition, lineY + 2, -1);
         y++;
      }
   }

   public Component getNarrationMessage() {
      return this.suggestions != null ? CommonComponents.NEW_LINE.copy().append(this.suggestions.getNarrationMessage()) : CommonComponents.EMPTY;
   }

   public boolean hasAllowedInput() {
      return this.currentParseIsMessage && !this.messagesAllowed ? false : !this.currentParseIsCommand || this.commandsAllowed;
   }

   public class SuggestionsList implements Renderable {
      private final Rect2i rect;
      private final String originalContents;
      private final List<Suggestion> suggestionList;
      private int offset;
      private int current;
      private Vec2 lastMouse = Vec2.ZERO;
      private boolean tabCycles;
      private int lastNarratedEntry;

      private SuggestionsList(final int x, final int y, final int width, final List<Suggestion> suggestionList, final boolean immediateNarration) {
         int listX = x - (CommandSuggestions.this.input.isBordered() ? 0 : 1);
         int listY = CommandSuggestions.this.anchorToBottom
            ? y - 3 - Math.min(suggestionList.size(), CommandSuggestions.this.suggestionLineLimit) * 12
            : y - (CommandSuggestions.this.input.isBordered() ? 1 : 0);
         this.rect = new Rect2i(listX, listY, width + 1, Math.min(suggestionList.size(), CommandSuggestions.this.suggestionLineLimit) * 12);
         this.originalContents = CommandSuggestions.this.input.getValue();
         this.lastNarratedEntry = immediateNarration ? -1 : 0;
         this.suggestionList = suggestionList;
         this.select(0);
      }

      @Override
      public void extractRenderState(final GuiGraphicsExtractor graphics) {
         int limit = Math.min(this.suggestionList.size(), CommandSuggestions.this.suggestionLineLimit);
         int unselectedColor = -5592406;
         boolean hasPrevious = this.offset > 0;
         boolean hasNext = this.suggestionList.size() > this.offset + limit;
         boolean limited = hasPrevious || hasNext;
         boolean mouseMoved = this.lastMouse.x != graphics.mouseX() || this.lastMouse.y != graphics.mouseY();
         if (mouseMoved) {
            this.lastMouse = new Vec2(graphics.mouseX(), graphics.mouseY());
         }

         if (limited) {
            graphics.fill(this.rect.getX(), this.rect.getY() - 1, this.rect.getX() + this.rect.getWidth(), this.rect.getY(), CommandSuggestions.this.fillColor);
            graphics.fill(
               this.rect.getX(),
               this.rect.getY() + this.rect.getHeight(),
               this.rect.getX() + this.rect.getWidth(),
               this.rect.getY() + this.rect.getHeight() + 1,
               CommandSuggestions.this.fillColor
            );
            if (hasPrevious) {
               for (int x = 0; x < this.rect.getWidth(); x++) {
                  if (x % 2 == 0) {
                     graphics.fill(this.rect.getX() + x, this.rect.getY() - 1, this.rect.getX() + x + 1, this.rect.getY(), -1);
                  }
               }
            }

            if (hasNext) {
               for (int x = 0; x < this.rect.getWidth(); x++) {
                  if (x % 2 == 0) {
                     graphics.fill(
                        this.rect.getX() + x,
                        this.rect.getY() + this.rect.getHeight(),
                        this.rect.getX() + x + 1,
                        this.rect.getY() + this.rect.getHeight() + 1,
                        -1
                     );
                  }
               }
            }
         }

         boolean hovered = false;

         for (int i = 0; i < limit; i++) {
            Suggestion suggestion = this.suggestionList.get(i + this.offset);
            graphics.fill(
               this.rect.getX(),
               this.rect.getY() + 12 * i,
               this.rect.getX() + this.rect.getWidth(),
               this.rect.getY() + 12 * i + 12,
               CommandSuggestions.this.fillColor
            );
            if (graphics.mouseX() > this.rect.getX()
               && graphics.mouseX() < this.rect.getX() + this.rect.getWidth()
               && graphics.mouseY() > this.rect.getY() + 12 * i
               && graphics.mouseY() < this.rect.getY() + 12 * i + 12) {
               if (mouseMoved) {
                  this.select(i + this.offset);
               }

               hovered = true;
            }

            graphics.text(
               CommandSuggestions.this.font,
               suggestion.getText(),
               this.rect.getX() + 1,
               this.rect.getY() + 2 + 12 * i,
               i + this.offset == this.current ? -256 : -5592406
            );
         }

         if (hovered) {
            Message tooltip = this.suggestionList.get(this.current).getTooltip();
            if (tooltip != null) {
               graphics.setTooltipForNextFrame(CommandSuggestions.this.font, ComponentUtils.fromMessage(tooltip), graphics.mouseX(), graphics.mouseY());
            }
         }

         if (this.rect.contains(graphics.mouseX(), graphics.mouseY())) {
            graphics.requestCursor(CursorTypes.POINTING_HAND);
         }
      }

      public boolean mouseClicked(final MouseButtonEvent event) {
         if (!event.isLeftMouse()) {
            return false;
         }

         int x = (int)event.x();
         int y = (int)event.y();
         if (!this.rect.contains(x, y)) {
            return false;
         }

         int line = (y - this.rect.getY()) / 12 + this.offset;
         if (line >= 0 && line < this.suggestionList.size()) {
            this.select(line);
            this.useSuggestion();
         }

         return true;
      }

      public boolean mouseScrolled(final double scroll) {
         int mouseX = (int)CommandSuggestions.this.minecraft.mouseHandler.getScaledXPos(CommandSuggestions.this.minecraft.getWindow());
         int mouseY = (int)CommandSuggestions.this.minecraft.mouseHandler.getScaledYPos(CommandSuggestions.this.minecraft.getWindow());
         if (this.rect.contains(mouseX, mouseY)) {
            this.offset = Math.clamp((int)(this.offset - scroll), 0, Math.max(this.suggestionList.size() - CommandSuggestions.this.suggestionLineLimit, 0));
            return true;
         } else {
            return false;
         }
      }

      public boolean keyPressed(final KeyEvent event) {
         if (event.isUp()) {
            this.cycle(-1);
            this.tabCycles = false;
            return true;
         }

         if (event.isDown()) {
            this.cycle(1);
            this.tabCycles = false;
            return true;
         }

         if (event.isCycleFocus()) {
            if (this.tabCycles) {
               this.cycle(event.hasShiftDown() ? -1 : 1);
            }

            this.useSuggestion();
            return true;
         } else if (event.isEscape()) {
            CommandSuggestions.this.hide();
            CommandSuggestions.this.input.setSuggestion(null);
            return true;
         } else {
            return false;
         }
      }

      public void cycle(final int direction) {
         this.select(this.current + direction);
         int first = this.offset;
         int last = this.offset + CommandSuggestions.this.suggestionLineLimit - 1;
         if (this.current < first) {
            this.offset = Math.clamp(this.current, 0, Math.max(this.suggestionList.size() - CommandSuggestions.this.suggestionLineLimit, 0));
         } else if (this.current > last) {
            this.offset = Math.clamp(
               this.current + CommandSuggestions.this.lineStartOffset - CommandSuggestions.this.suggestionLineLimit,
               0,
               Math.max(this.suggestionList.size() - CommandSuggestions.this.suggestionLineLimit, 0)
            );
         }
      }

      public void select(final int index) {
         this.current = index;
         if (this.current < 0) {
            this.current = this.current + this.suggestionList.size();
         }

         if (this.current >= this.suggestionList.size()) {
            this.current = this.current - this.suggestionList.size();
         }

         Suggestion suggestion = this.suggestionList.get(this.current);
         CommandSuggestions.this.input
            .setSuggestion(CommandSuggestions.calculateSuggestionSuffix(CommandSuggestions.this.input.getValue(), suggestion.apply(this.originalContents)));
         if (this.lastNarratedEntry != this.current) {
            CommandSuggestions.this.minecraft.getNarrator().saySystemNow(this.getNarrationMessage());
         }
      }

      public void useSuggestion() {
         Suggestion suggestion = this.suggestionList.get(this.current);
         CommandSuggestions.this.keepSuggestions = true;
         CommandSuggestions.this.input.setValue(suggestion.apply(this.originalContents));
         int end = suggestion.getRange().getStart() + suggestion.getText().length();
         CommandSuggestions.this.input.setCursorPosition(end);
         CommandSuggestions.this.input.setHighlightPos(end);
         this.select(this.current);
         CommandSuggestions.this.keepSuggestions = false;
         this.tabCycles = true;
      }

      private Component getNarrationMessage() {
         this.lastNarratedEntry = this.current;
         Suggestion suggestion = this.suggestionList.get(this.current);
         Message tooltip = suggestion.getTooltip();
         return tooltip != null
            ? Component.translatable(
               "narration.suggestion.tooltip", this.current + 1, this.suggestionList.size(), suggestion.getText(), Component.translationArg(tooltip)
            )
            : Component.translatable("narration.suggestion", this.current + 1, this.suggestionList.size(), suggestion.getText());
      }
   }
}
