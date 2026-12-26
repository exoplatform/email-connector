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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class HiddenCharactersTest {

  private static final String ENGLAND = text(0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F);

  @Test
  void whatAReaderCannotSeeIsFound() {
    for (int hidden : new int[] { 0x00AD, 0x034F, 0x061C, 0x115F, 0x1160, 0x17B4, 0x180B, 0x180E, 0x200B, 0x200C, 0x200D, 0x200E, 0x200F,
        0x202E, 0x2060, 0x2065, 0x2066, 0x2800, 0x3164, 0xFE0F, 0xFEFF, 0xFFA0, 0xFFF0, 0xE0000, 0xE0041, 0xE0080, 0xE0101, 0xE01F0, 0xE0FFF }) {
      String character = text(hidden);
      assertTrue(HiddenCharacters.isIn("invoice" + character), Integer.toHexString(hidden));
      assertTrue(HiddenCharacters.isIn(character + "invoice"), Integer.toHexString(hidden));
      assertTrue(HiddenCharacters.isIn("pay\u00E9" + character + "e"), Integer.toHexString(hidden));
      assertTrue(HiddenCharacters.readAlike("Invoice", character + "in" + character + "voice "), Integer.toHexString(hidden));
    }
    for (String text : List.of(text(0x2764, 0xFE0F, 0xFE0F), text(0x1F469, 0x200D), text(0x1F469, 0x200D, 0x200D, 0x1F4BB), text('e', 0x0301, 0x200C, 0x062E),
                               text(0x0D28, 0x0D4D, 0x200D, 0x200D), text(0x0D28, 0x0D4D, 0x200C), text(0x0301, 0x200D, 0x062E),
                               text(0x0645, 0x200C, 'a'), text('1', 0x200D, '2'), text('4', 0xFE0F), text('4', 0xFE0F, 'a'), text('4', 0xFE00, 0x20E3), text('4', 0xE0101),
                               text('*', 0xE01EF), text('a', 0xFE0F, 0x20E3), text(0x1F469, 0xFE00), text(0x1F469, 0x180B), text(0x1820, 0xFE0F), text(0x1F3F4, 0xE0067), text(0x845B, 0xE0100, 0xE0101))) {
      assertTrue(HiddenCharacters.isIn(text), text);
    }
  }

  @Test
  void whatBelongsToTheWritingIsKept() {
    for (String text : List.of("", "Factures pay\u00E9es", text(0x2764, 0xFE0F, 0x200D, 0x1F525), text(0x1F469, 0x200D, 0x1F4BB),
                               text(0x1F469, 0x1F3FD, 0x200D, 0x1F4BB), text('1', 0xFE0F, 0x20E3), text('#', 0xFE0F, 0x20E3), text(0x1820, 0x180B), text(0x1820, 0x180B, 0x200D, 0x1821), text(0x845B, 0xE0100),
                               text(0x0645, 0x06CC, 0x200C, 0x062E), text(0x0915, 0x094D, 0x200D, 0x0937), text(0x0628, 0x0650, 0x200C, 0x062E),
                               text(0x0D28, 0x0D4D, 0x200D), "Go " + ENGLAND,
                               "\u05D7\u05E9\u05D1\u05D5\u05DF", "\u0641\u0627\u062A\u0648\u0631\u0629")) {
      assertFalse(HiddenCharacters.isIn(text), text);
    }
    assertFalse(HiddenCharacters.isIn(null));
  }

  @Test
  void namesThatShowDifferentlyDiffer() {
    assertFalse(HiddenCharacters.readAlike("Bills", "Bill"));
    assertFalse(HiddenCharacters.readAlike("Bills", null));
    assertTrue(HiddenCharacters.readAlike(null, null));
    assertTrue(HiddenCharacters.readAlike("\u3000Bills", "bills"));
    assertTrue(HiddenCharacters.readAlike("Factures\u00A0: r\u00E9union\u00A0", "Factures : re\u0301union"));
    assertTrue(HiddenCharacters.lookSame("Bi\u200Blls", "Bills"));
    assertTrue(HiddenCharacters.lookSame("Cafe\u200B\u0301", "Caf\u00E9"));
    assertFalse(HiddenCharacters.lookSame("bills", "Bills"));
    assertEquals("a\u00A0b", HiddenCharacters.withoutOuterSpaces("\u00A0 \u3000a\u00A0b\u00A0\n"));
    assertEquals(null, HiddenCharacters.withoutOuterSpaces("\u00A0"));
    assertEquals(null, HiddenCharacters.withoutOuterSpaces("\u0001"));
    assertEquals("Facture : 12\n", HiddenCharacters.withOrdinarySpaces("Facture\u00A0:\u202F12\n"));
    assertEquals("\u682A\u5F0F\u3000\u5C71\u7530", HiddenCharacters.withOrdinarySpaces("\u682A\u5F0F\u3000\u5C71\u7530"));
    assertEquals(null, HiddenCharacters.withOrdinarySpaces(null));
    assertEquals(null, HiddenCharacters.withoutOuterSpaces(null));
    assertEquals(7, ENGLAND.codePointCount(0, ENGLAND.length()));
  }

  private static String text(int... characters) {
    return new String(characters, 0, characters.length);
  }

}
