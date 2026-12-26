/**
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.utils;

import java.lang.Character.UnicodeScript;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

/**
 * The characters a reader can't see in a text: what a user approves on a card must not
 * hold one, and two names that differ by them only are the same name to the user.
 */
public final class HiddenCharacters {

  private static final int                ZERO_WIDTH_NON_JOINER = 0x200C;

  private static final int                ZERO_WIDTH_JOINER     = 0x200D;

  /** Those that are no format character for Unicode: fillers, a blank pattern, a joiner. */
  private static final Set<Integer>       BLANKS                = Set.of(0x034F,
                                                                         0x115F,
                                                                         0x1160,
                                                                         0x17B4,
                                                                         0x17B5,
                                                                         0x2800,
                                                                         0x3164,
                                                                         0xFFA0);

  /** The scripts whose letters a joiner never shapes. */
  private static final Set<UnicodeScript> UNJOINED              = Set.of(UnicodeScript.LATIN,
                                                                         UnicodeScript.GREEK,
                                                                         UnicodeScript.CYRILLIC,
                                                                         UnicodeScript.HEBREW,
                                                                         UnicodeScript.HAN,
                                                                         UnicodeScript.HIRAGANA,
                                                                         UnicodeScript.KATAKANA,
                                                                         UnicodeScript.HANGUL,
                                                                         UnicodeScript.COMMON,
                                                                         UnicodeScript.INHERITED,
                                                                         UnicodeScript.UNKNOWN);

  /** The flags written with characters that don't show: England, Scotland, Wales. */
  private static final String[]           TAGGED_FLAGS          = { flag("gbeng"), flag("gbsct"), flag("gbwls") };

  private HiddenCharacters() {
  }

  /**
   * @param text a text, or null
   * @return whether it holds a character that doesn't show. One that is part of the writing
   *         is none: a joiner between two letters it shapes, or two emojis; a variation
   *         selector right after an emoji, a keycap's character or an ideograph; the flags
   *         of England, Scotland and Wales
   */
  public static boolean isIn(String text) {
    if (text == null) {
      return false;
    }
    int[] characters = StringUtils.replaceEach(text, TAGGED_FLAGS, new String[] { ".", ".", "." }).codePoints().toArray();
    for (int i = 0; i < characters.length; i++) {
      if (isHidden(characters[i]) && !isWriting(characters, i)) {
        return true;
      }
    }
    return false;
  }

  /**
   * @param one a name, or null
   * @param other another, or null
   * @return whether a reader sees the same name, but for the case of its letters
   */
  public static boolean readAlike(String one, String other) {
    return StringUtils.equalsIgnoreCase(visible(one), visible(other));
  }

  /**
   * @param text a text, or null
   * @return it without its hidden characters nor the spaces around it
   */
  private static String visible(String text) {
    return text == null ? null
                        : text.codePoints()
                              .filter(character -> !isHidden(character))
                              .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                              .toString()
                              .strip();
  }

  /**
   * @param character a character
   * @return whether it doesn't show by itself
   */
  private static boolean isHidden(int character) {
    return Character.getType(character) == Character.FORMAT || BLANKS.contains(character) || isSelector(character);
  }

  /**
   * @param character a character
   * @return whether it selects how the one before it is drawn
   */
  private static boolean isSelector(int character) {
    return character >= 0xFE00 && character <= 0xFE0F || character >= 0xE0100 && character <= 0xE01EF
        || character >= 0x180B && character <= 0x180D || character == 0x180F;
  }

  /**
   * @param characters a text
   * @param index a hidden character's place in it
   * @return whether it is part of the writing there
   */
  private static boolean isWriting(int[] characters, int index) {
    if (index == 0) {
      return false;
    }
    int character = characters[index];
    int previous = characters[index - 1];
    if (isSelector(character)) {
      return Character.isEmoji(previous) || Character.isIdeographic(previous)
          || UnicodeScript.of(previous) == UnicodeScript.MONGOLIAN && !isHidden(previous);
    }
    if (character != ZERO_WIDTH_JOINER && character != ZERO_WIDTH_NON_JOINER || index == characters.length - 1) {
      return false;
    }
    int next = characters[index + 1];
    if (isSelector(previous) && index > 1) {
      previous = characters[index - 2];
    }
    return isPicture(previous) && isPicture(next) || isShaped(previous) && isShaped(next);
  }

  /**
   * @param character a character
   * @return whether it is an emoji, but not a digit nor a sign that may become one
   */
  private static boolean isPicture(int character) {
    return character > 0x7F && Character.isEmoji(character);
  }

  /**
   * @param character a character
   * @return whether it is of a script whose letters a joiner shapes
   */
  private static boolean isShaped(int character) {
    return !isHidden(character) && !UNJOINED.contains(UnicodeScript.of(character));
  }

  /**
   * @param region a region's code
   * @return its flag: a black flag, the code in tag characters and their end
   */
  private static String flag(String region) {
    StringBuilder flag = new StringBuilder().appendCodePoint(0x1F3F4);
    region.chars().forEach(letter -> flag.appendCodePoint(0xE0000 + letter));
    return flag.appendCodePoint(0xE007F).toString();
  }

}
