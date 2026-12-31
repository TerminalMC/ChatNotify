/*
 * Copyright 2026 TerminalMC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.terminalmc.chatnotify.util.text;

import dev.terminalmc.chatnotify.ChatNotify;
import dev.terminalmc.chatnotify.config.Config;
import dev.terminalmc.chatnotify.config.TextStyle;
import dev.terminalmc.chatnotify.config.Trigger;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StyleUtil {

    private static boolean debug = false;

    private StyleUtil() {
    }

    public static Component restyle(
            Component msg,
            String cleanStr,
            Trigger trig,
            @Nullable Matcher matcher,
            @Nullable Component keyMatch,
            TextStyle textStyle,
            boolean restyleAllInstances
    ) {
        debug = Config.get().debugMode == Config.DebugMode.ALL;
        if (!textStyle.isEnabled())
            return msg;
        try {
            // Convert message into a format suitable for recursive processing
            Component converted = FormatUtil.convertToStyledLiteral(msg.copy());
            if (debug) {
                ChatNotify.LOG.warn("Converting message prior to initiating restyle");
                ChatNotify.LOG.warn("Converted text:");
                ChatNotify.LOG.warn("{}", converted.getString());
                ChatNotify.LOG.warn("Converted tree:");
                ChatNotify.LOG.warn("{}", converted.toString());
            }

            // Restyle, using style string if possible
            boolean restyled = false;
            if (trig.styleTarget.enabled && !trig.styleTarget.string.isBlank()) {
                switch (trig.styleTarget.type) {
                    case NORMAL -> {
                        Matcher m = styleSearch(cleanStr, trig.styleTarget.string);
                        if (m.find()) {
                            restyled = true;
                            do {
                                converted = restyleLeaves(converted, textStyle, m.start(), m.end());
                            } while (restyleAllInstances && m.find());
                            msg = converted;
                        }
                    }
                    case REGEX -> {
                        if (trig.styleTarget.pattern != null) {
                            Matcher m = trig.styleTarget.pattern.matcher(cleanStr);
                            if (m.find()) {
                                restyled = true;
                                do {
                                    converted =
                                            restyleLeaves(converted, textStyle, m.start(), m.end());
                                } while (restyleAllInstances && m.find());
                                msg = converted;
                            }
                        }
                    }
                    case CAPTURING -> {
                        if (matcher == null)
                            break;
                        if (trig.type == Trigger.Type.REGEX && matcher.groupCount() >= 1) {
                            for (int i = 1; i <= matcher.groupCount(); i++) {
                                if (trig.styleTarget.groupIndexes.contains(i)) {
                                    restyled = true;
                                    msg = restyleLeaves(
                                            converted,
                                            textStyle,
                                            matcher.start(i),
                                            matcher.end(i)
                                    );
                                }
                            }
                        }
                    }
                }
            }
            // If style string not usable, attempt to restyle trigger
            if (!restyled) {
                if (debug) {
                    ChatNotify.LOG.warn(
                            "Style target '{}' (type {})",
                            trig.styleTarget.string,
                            trig.styleTarget.type
                    );
                    ChatNotify.LOG.warn("Defaulting to trigger restyle");
                }
                switch (trig.type) {
                    case NORMAL -> {
                        if (matcher == null)
                            break;
                        do {
                            msg = restyleLeaves(
                                    converted,
                                    textStyle,
                                    matcher.start() + matcher.group(1).length(),
                                    matcher.end() - matcher.group(2).length()
                            );
                        } while (restyleAllInstances && matcher.find());
                    }
                    case REGEX -> {
                        if (matcher == null)
                            break;
                        do {
                            msg = restyleLeaves(
                                    converted,
                                    textStyle,
                                    matcher.start(),
                                    matcher.end()
                            );
                        } while (restyleAllInstances && matcher.find());
                    }
                    case KEY -> {
                        if (keyMatch == null)
                            break;
                        msg = restyleKey(msg, keyMatch, textStyle);
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            if (debug)
                ChatNotify.LOG.warn("Restyle error", e);
        }
        return msg;
    }

    /**
     * Performs a case-insensitive substring search for the string within the message.
     *
     * @param msg the message to search.
     * @param str the string to search for.
     * @return the {@link Matcher} for the search.
     */
    public static Matcher styleSearch(String msg, String str) {
        return Pattern.compile("(?iU)" + Pattern.quote(str)).matcher(msg);
    }

    /**
     * Overwrites the existing style of the message with the specified style at all levels.
     *
     * @param msg   the message to restyle.
     * @param style the {@link TextStyle} to apply.
     * @return the restyled message.
     */
    private static Component restyleAll(Component msg, TextStyle style) {
        MutableComponent copy = msg.copy();
        copy.setStyle(applyStyle(msg.getStyle(), style));
        if (copy.getContents() instanceof TranslatableContents tc) {
            Object[] args = tc.getArgs();
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Component c) {
                    args[i] = restyleAll(c, style);
                }
            }
        }
        copy.getSiblings().replaceAll((sibling) -> restyleAll(sibling, style));
        return copy;
    }

    /**
     * Uses a recursive traversal algorithm to apply the specified style to only the specified
     * substring of the message.
     *
     * @param msg   the message to restyle.
     * @param style the {@link TextStyle} to apply.
     * @param start the index of the first character in the substring.
     * @param end   the index after the last character in the substring.
     * @return the restyled message.
     */
    private static Component restyleLeaves(Component msg, TextStyle style, int start, int end) {
        return recursiveRestyle(msg.copy(), style, start, end, 0);
    }

    /**
     * Recursive traversal restyling algorithm.
     * <p>
     * Note: Unable to process format codes or translatable components, use
     * {@link FormatUtil#convertToStyledLiteral} prior to invoking this method.
     *
     * @param msg   the message to restyle.
     * @param style the style to apply.
     * @param start the root string index of the first character in the substring.
     * @param end   the root string index after the last character in the substring.
     * @param index the index of the start of {@code msg} in the root string.
     * @return the message, restyled if applicable.
     */
    private static MutableComponent recursiveRestyle(
            MutableComponent msg,
            TextStyle style,
            int start,
            int end,
            int index
    ) {
        if (debug)
            ChatNotify.LOG.warn(
                    "recursiveRestyle('{}', {}, {}, {})",
                    msg.getString(),
                    start,
                    end,
                    index
            );

        // Detach siblings
        List<Component> oldSiblings = new ArrayList<>(msg.getSiblings());
        msg.getSiblings().clear();

        // Restyle contents
        if (msg.getContents() instanceof PlainTextContents contents) {
            if (debug)
                ChatNotify.LOG.warn("PlainTextContents");
            String str = contents.text();
            if (index >= start && index + str.length() <= end) {
                // Current substring is completely contained in target substring
                msg.withStyle(style.getStyle());
            } else if (index + str.length() > start && index < end) {
                // Target substring partially overlaps current substring, so restyle
                // by splitting into (up to) 3 components; before, target, and after
                Style oldStyle = msg.getStyle();
                msg = Component.empty().withStyle(oldStyle);

                int localStart = Math.max(0, start - index);
                int localEnd = Math.min(str.length(), end - index);

                String part1 = str.substring(0, localStart);
                if (!part1.isEmpty())
                    msg.append(Component.literal(part1));

                String part2 = str.substring(localStart, localEnd);
                if (!part2.isEmpty())
                    msg.append(Component.literal(part2).withStyle(style.getStyle()));

                String part3 = str.substring(localEnd);
                if (!part3.isEmpty())
                    msg.append(Component.literal(part3));
            }
            index += str.length();
        } else {
            index += msg.getString().length();
        }

        // Recurse for original siblings and re-attach
        List<Component> siblings = msg.getSiblings();
        for (Component sibling : oldSiblings) {
            String str = sibling.getString();
            if (index + str.length() >= start && index < end) {
                // Sibling overlaps with target substring, recurse
                siblings.add(recursiveRestyle(sibling.copy(), style, start, end, index));
            } else {
                siblings.add(sibling);
            }
            index += str.length();
        }

        return msg;
    }

    /**
     * Uses a recursive traversal algorithm to get a substring of a message with its original
     * style.
     *
     * @param msg   the message to get a substring of.
     * @param start the index of the first character in the substring.
     * @param end   the index after the last character in the substring.
     * @return a substring of the message, with all of its original style.
     */
    public static Component styledSubstring(Component msg, int start, int end) {
        return recursiveStyledSubstring(msg.copy(), start, end, 0);
    }

    /**
     * Recursive traversal algorithm to get a substring of a message with its original style.
     * <p>
     * Note: Unable to process format codes or translatable components, use
     * {@link FormatUtil#convertToStyledLiteral} prior to invoking this method.
     *
     * @param msg   the message to get a substring of.
     * @param start the root string index of the first character in the substring.
     * @param end   the root string index after the last character in the substring.
     * @param index the index of the start of {@code msg} in the root string.
     * @return a substring of the message, with all of its original style.
     */
    private static MutableComponent recursiveStyledSubstring(
            MutableComponent msg,
            int start,
            int end,
            int index
    ) {
        if (debug)
            ChatNotify.LOG.warn(
                    "recursiveStyledSubstring('{}', {}, {}, {})",
                    msg.getString(),
                    start,
                    end,
                    index
            );

        // Detach siblings
        List<Component> oldSiblings = new ArrayList<>(msg.getSiblings());
        msg.getSiblings().clear();

        // Add contents with original style.
        if (msg.getContents() instanceof PlainTextContents contents) {
            if (debug)
                ChatNotify.LOG.warn("PlainTextContents");
            Style oldStyle = msg.getStyle();
            msg = Component.empty().withStyle(oldStyle);

            String str = contents.text();
            if (index + str.length() > start && index < end) {
                // Target substring overlaps with current substring,
                // so add the included section with its original style
                int localStart = Math.max(0, start - index);
                int localEnd = Math.min(str.length(), end - index);

                msg.append(Component.literal(str.substring(localStart, localEnd)));
            }
            index += str.length();
        } else {
            index += msg.getString().length();
        }

        // Recurse for original siblings and re-attach
        List<Component> siblings = msg.getSiblings();
        for (Component sibling : oldSiblings) {
            String str = sibling.getString();
            if (index + str.length() >= start && index < end) {
                // Sibling overlaps with target substring, recurse
                siblings.add(recursiveStyledSubstring(sibling.copy(), start, end, index));
            }
            index += str.length();
        }

        return msg;
    }

    /**
     * Performs a depth-first traversal of the message, searching for the {@code keyMatch} object.
     * <p>
     * If found, the object and all its children (if any) are restyled.
     *
     * @param msg       the message to search.
     * @param keyMatch  the object to search for.
     * @param textStyle the style to use in restyling.
     * @return the message, restyled if the object was found.
     */
    public static Component restyleKey(
            Component msg,
            Component keyMatch,
            TextStyle textStyle
    ) {
        if (keyMatch == msg) {
            return restyleAll(msg, textStyle);
        } else {
            msg.getSiblings().replaceAll((sibling) -> restyleKey(sibling, keyMatch, textStyle));
        }
        return msg;
    }

    /**
     * For each enabled field of the specified {@link TextStyle}, overrides the corresponding
     * {@link Style} field.
     *
     * @param style     the {@link Style} to apply to.
     * @param textStyle the {@link TextStyle} to apply.
     * @return the {@link Style}, with the {@link TextStyle} applied.
     */
    private static Style applyStyle(Style style, TextStyle textStyle) {
        if (!textStyle.bold.equals(TextStyle.FormatMode.DISABLED))
            style = style.withBold(
                    textStyle.bold.equals(TextStyle.FormatMode.ON)
            );
        if (!textStyle.italic.equals(TextStyle.FormatMode.DISABLED))
            style = style.withItalic(
                    textStyle.italic.equals(TextStyle.FormatMode.ON)
            );
        if (!textStyle.underlined.equals(TextStyle.FormatMode.DISABLED))
            style = style.withUnderlined(
                    textStyle.underlined.equals(TextStyle.FormatMode.ON)
            );
        if (!textStyle.strikethrough.equals(TextStyle.FormatMode.DISABLED))
            style = style.withStrikethrough(
                    textStyle.strikethrough.equals(TextStyle.FormatMode.ON)
            );
        if (!textStyle.obfuscated.equals(TextStyle.FormatMode.DISABLED))
            style = style.withObfuscated(
                    textStyle.obfuscated.equals(TextStyle.FormatMode.ON)
            );
        if (textStyle.doColor)
            style = style.withColor(
                    textStyle.getTextColor()
            );
        return style;
    }
}
