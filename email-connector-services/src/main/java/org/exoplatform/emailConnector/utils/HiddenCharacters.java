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
import java.text.Normalizer;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

/**
 * The characters a reader can't see in a text: what a user approves on a card must not
 * hold one, and two names that differ by them only are the same name to the user.
 */
public final class HiddenCharacters {

  private static final int                ZERO_WIDTH_NON_JOINER = 0x200C;

  private static final int                ZERO_WIDTH_JOINER     = 0x200D;

  /** Follows a digit or a sign and its selector to draw a key. */
  private static final int                KEYCAP                = 0x20E3;

  /** Those that are no format character for Unicode: fillers, a blank pattern, a joiner. */
  private static final Set<Integer>       BLANKS                = Set.of(0x034F,
                                                                         0x115F,
                                                                         0x1160,
                                                                         0x17B4,
                                                                         0x17B5,
                                                                         0x2800,
                                                                         0x3164,
                                                                         0xFFA0);

  /** The spaces that look like the ordinary one but keep a line together. */
  private static final Set<Integer>       NON_BREAKING_SPACES   = Set.of(0x00A0, 0x2007, 0x202F);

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
   * @param one a name, or null
   * @param other another, or null
   * @return whether a reader sees the very same name
   */
  public static boolean lookSame(String one, String other) {
    return StringUtils.equals(visible(one), visible(other));
  }

  /**
   * @param text a text, or null
   * @return it without the spaces around it, of any kind; null when nothing is left
   */
  public static String withoutOuterSpaces(String text) {
    if (text == null) {
      return null;
    }
    int start = 0;
    int end = text.length();
    while (start < end && isSpace(text.charAt(start))) {
      start++;
    }
    while (end > start && isSpace(text.charAt(end - 1))) {
      end--;
    }
    return start == end ? null : text.substring(start, end);
  }

  /**
   * @param text a text, or null
   * @return it with ordinary spaces in place of the non-breaking ones; any other space,
   *         such as the full-width one of Japanese, is another character to its reader
   */
  public static String withOrdinarySpaces(String text) {
    return text == null ? null
                        : text.codePoints()
                              .map(character -> NON_BREAKING_SPACES.contains(character) ? ' ' : character)
                              .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                              .toString();
  }

  /**
   * @param character a character
   * @return whether it is a space, one that doesn't break a line included, or a control
   *         character, which trimming a text removes as well
   */
  private static boolean isSpace(int character) {
    return character < ' ' || Character.isWhitespace(character) || Character.isSpaceChar(character);
  }

  /**
   * @param text a text, or null
   * @return it as it shows: without its hidden characters nor the spaces around it, every
   *         space the same, and an accent written one way
   */
  private static String visible(String text) {
    return text == null ? null
                        : Normalizer.normalize(text.codePoints()
                                                   .filter(character -> !isHidden(character))
                                                   .map(character -> isSpace(character) ? ' ' : character)
                                                   .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append),
                                               Normalizer.Form.NFC)
                                    .strip();
  }

  /**
   * @param character a character
   * @return whether it doesn't show by itself
   */
  private static boolean isHidden(int character) {
    return Character.getType(character) == Character.FORMAT || BLANKS.contains(character) || isSelector(character)
        || isReserved(character);
  }

  /**
   * @param character a character
   * @return whether Unicode keeps its place for characters that don't show, given or not yet
   */
  private static boolean isReserved(int character) {
    return character == 0x2065 || character >= 0xFFF0 && character <= 0xFFF8 || character >= 0xE0000 && character <= 0xE0FFF;
  }

  /**
   * @param character a character
   * @return whether it selects how the one before it is drawn
   */
  private static boolean isSelector(int character) {
    return isCommonSelector(character) || isMongolianSelector(character);
  }

  /**
   * @param character a character
   * @return whether it is a selector for emojis or ideographs
   */
  private static boolean isCommonSelector(int character) {
    return character >= 0xFE00 && character <= 0xFE0F || character >= 0xE0100 && character <= 0xE01EF;
  }

  /**
   * @param character a character
   * @return whether it is a selector for Mongolian letters
   */
  private static boolean isMongolianSelector(int character) {
    return character >= 0x180B && character <= 0x180D || character == 0x180F;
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
    if (isMongolianSelector(character)) {
      return UnicodeScript.of(previous) == UnicodeScript.MONGOLIAN && !isHidden(previous);
    } else if (isCommonSelector(character)) {
      boolean emojiStyle = character == 0xFE0E || character == 0xFE0F;
      boolean keycap = index + 1 < characters.length && characters[index + 1] == KEYCAP && Character.isEmoji(previous);
      return Character.isIdeographic(previous) || emojiStyle && (isPicture(previous) || keycap);
    }
    if (character != ZERO_WIDTH_JOINER && character != ZERO_WIDTH_NON_JOINER) {
      return false;
    } else if (character == ZERO_WIDTH_JOINER && isVirama(previous)) {
      return true;
    } else if (index == characters.length - 1) {
      return false;
    }
    int next = characters[index + 1];
    int place = isSelector(previous) && index > 1 ? index - 2 : index - 1;
    return isPicture(characters[place]) && isPicture(next) || isShaped(letterAt(characters, place)) && isShaped(next);
  }

  /**
   * @param characters a text
   * @param index a place in it
   * @return the letter there, or the one that carries the vowel mark there
   */
  private static int letterAt(int[] characters, int index) {
    int place = index;
    while (place > 0 && UnicodeScript.of(characters[place]) == UnicodeScript.INHERITED && !isHidden(characters[place])) {
      place--;
    }
    return characters[place];
  }

  /**
   * @param character a character
   * @return whether it is the sign that ends an Indic letter without its vowel, which a
   *         joiner may follow at the end of a word
   */
  private static boolean isVirama(int character) {
    return Character.getType(character) == Character.NON_SPACING_MARK && isShaped(character)
        && StringUtils.endsWith(Character.getName(character), "SIGN VIRAMA");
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
