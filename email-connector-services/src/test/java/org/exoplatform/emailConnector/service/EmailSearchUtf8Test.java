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
package org.exoplatform.emailConnector.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Properties;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.search.NotTerm;
import jakarta.mail.search.SearchTerm;
import jakarta.mail.search.SubjectTerm;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.eclipse.angus.mail.iap.BadCommandException;
import org.eclipse.angus.mail.iap.Protocol;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPFolder.ProtocolCommand;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.eclipse.angus.mail.imap.protocol.MessageSet;
import org.eclipse.angus.mail.imap.protocol.SearchSequence;

import org.exoplatform.emailConnector.model.EmailSearchCriteria;

/**
 * A search for words with accents on a mail server that enabled UTF-8 (EXO-96058). The
 * search command is written by JavaMail's own IMAP {@code SEARCH} serializer on a
 * protocol that reports UTF-8 as enabled, so what is asserted is the bytes the server
 * receives; the search path is driven through a mocked folder and protocol.
 */
public class EmailSearchUtf8Test {

  private static final String ACCENTED = "audit sécurité";

  /**
   * The words with accents reach a UTF-8 session as their UTF-8 bytes, inside a quoted
   * string: « é » is {@code C3 A9}, never the lone ISO-8859-1 byte {@code E9} that the
   * server refused with {@code BAD Could not parse command}.
   *
   * @throws Exception when the term cannot be written
   */
  @Test
  void accentedWordsReachAUtf8ServerAsUtf8Bytes() throws Exception {
    SearchTerm term = EmailBoxService.buildEmailSearchTerm(criteria(ACCENTED), null);

    byte[] wire = imapSearch(EmailBoxService.utf8WireTerm(term));

    byte[] quoted = ("\"" + ACCENTED + "\"").getBytes(StandardCharsets.UTF_8);
    assertEquals(2, occurrences(wire, quoted), "the subject and the sender, each as UTF-8");
    assertEquals(0, occurrences(wire, new byte[] { 's', (byte) 0xE9, 'c' }), "no ISO-8859-1 byte");
  }

  /**
   * The term as built, handed to JavaMail unchanged, is what the server refused: the same
   * serializer writes the ISO-8859-1 byte. This is the case the fix exists for.
   *
   * @throws Exception when the term cannot be written
   */
  @Test
  void theTermAsBuiltWritesIso88591BytesOnAUtf8Session() throws Exception {
    SearchTerm term = EmailBoxService.buildEmailSearchTerm(criteria(ACCENTED), null);

    byte[] wire = imapSearch(term);

    assertEquals(2, occurrences(wire, new byte[] { 's', (byte) 0xE9, 'c' }));
  }

  /**
   * Every text term of the advanced search is re-encoded, through AND, OR and NOT, and an
   * ASCII text is left as it is.
   *
   * @throws Exception when the term cannot be written
   */
  @Test
  void everyTextTermIsReEncodedAndAsciiIsUnchanged() throws Exception {
    EmailSearchCriteria criteria = criteria("café");
    criteria.setFrom("Hélène");
    criteria.setTo("Zoë");
    criteria.setWords("réunion");
    SearchTerm term = new NotTerm(EmailBoxService.buildEmailSearchTerm(criteria, new Date(0)));

    String wire = new String(imapSearch(EmailBoxService.utf8WireTerm(term)), StandardCharsets.UTF_8);

    for (String text : new String[] { "\"café\"", "\"Hélène\"", "\"Zoë\"", "\"réunion\"" }) {
      assertTrue(wire.contains(text), text + " in " + wire);
    }
    assertEquals("budget", EmailBoxService.utf8WireText("budget"));
    SubjectTerm ascii = new SubjectTerm("budget");
    assertEquals("budget", ((SubjectTerm) EmailBoxService.utf8WireTerm(ascii)).getPattern());
  }

  /**
   * On a UTF-8 session the accented search runs at the protocol level with the
   * re-encoded term, over the whole folder, and the plain folder search -- which would
   * match on the client after a refusal -- is never called.
   *
   * @throws Exception when the search fails
   */
  @Test
  void anAccentedSearchOnAUtf8SessionRunsAtTheProtocolLevel() throws Exception {
    IMAPProtocol protocol = mock(IMAPProtocol.class);
    when(protocol.supportsUtf8()).thenReturn(true);
    when(protocol.search(any(SearchTerm.class))).thenReturn(new int[] { 3, 7 });
    IMAPFolder folder = folderOn(protocol);
    Message third = mock(Message.class);
    Message seventh = mock(Message.class);
    when(folder.getMessage(3)).thenReturn(third);
    when(folder.getMessage(7)).thenReturn(seventh);
    SubjectTerm term = new SubjectTerm(ACCENTED);

    Message[] found = EmailBoxService.searchFolder(folder, term, null);

    assertArrayEquals(new Message[] { third, seventh }, found);
    ArgumentCaptor<SearchTerm> sent = ArgumentCaptor.forClass(SearchTerm.class);
    verify(protocol).search(sent.capture());
    assertEquals(EmailBoxService.utf8WireText(ACCENTED), ((SubjectTerm) sent.getValue()).getPattern());
    verify(folder, never()).search(any(SearchTerm.class));
  }

  /**
   * Among given messages, the protocol-level search is restricted to their numbers.
   *
   * @throws Exception when the search fails
   */
  @Test
  void anAccentedSearchAmongMessagesIsRestrictedToThem() throws Exception {
    IMAPProtocol protocol = mock(IMAPProtocol.class);
    when(protocol.supportsUtf8()).thenReturn(true);
    ArgumentCaptor<MessageSet[]> sets = ArgumentCaptor.forClass(MessageSet[].class);
    when(protocol.search(sets.capture(), any(SearchTerm.class))).thenReturn(new int[] { 9 });
    IMAPFolder folder = folderOn(protocol);
    Message ninth = mock(Message.class);
    when(folder.getMessage(9)).thenReturn(ninth);

    Message[] found = EmailBoxService.searchFolder(folder, new SubjectTerm(ACCENTED), new Message[] { numbered(9), numbered(4) });

    assertArrayEquals(new Message[] { ninth }, found);
    assertEquals("4,9", MessageSet.toString(sets.getValue()));
    verify(folder, never()).search(any(SearchTerm.class), any(Message[].class));
  }

  /**
   * A refusal of the protocol-level search is an error, never a silent client-side match.
   *
   * @throws Exception when the mocks cannot be set up
   */
  @Test
  void aRefusedAccentedSearchIsAnError() throws Exception {
    IMAPProtocol protocol = mock(IMAPProtocol.class);
    when(protocol.supportsUtf8()).thenReturn(true);
    when(protocol.search(any(SearchTerm.class))).thenThrow(new BadCommandException("BAD Could not parse command"));
    IMAPFolder folder = folderOn(protocol);

    assertThrows(MessagingException.class, () -> EmailBoxService.searchFolder(folder, new SubjectTerm(ACCENTED), null));
    verify(folder, never()).search(any(SearchTerm.class));
  }

  /**
   * A session without UTF-8 keeps the folder search (JavaMail then sends
   * {@code CHARSET UTF-8} with literals), with the term as built.
   *
   * @throws Exception when the search fails
   */
  @Test
  void anAccentedSearchWithoutUtf8KeepsTheFolderSearch() throws Exception {
    IMAPProtocol protocol = mock(IMAPProtocol.class);
    when(protocol.supportsUtf8()).thenReturn(false);
    IMAPFolder folder = folderOn(protocol);
    Message[] matches = new Message[] { mock(Message.class) };
    SubjectTerm term = new SubjectTerm(ACCENTED);
    when(folder.search(term)).thenReturn(matches);

    assertSame(matches, EmailBoxService.searchFolder(folder, term, null));
    verify(protocol, never()).search(any(SearchTerm.class));
  }

  /**
   * An ASCII search keeps the folder search and never asks the protocol.
   *
   * @throws Exception when the search fails
   */
  @Test
  void anAsciiSearchKeepsTheFolderSearch() throws Exception {
    IMAPFolder folder = mock(IMAPFolder.class);
    Message[] matches = new Message[0];
    SubjectTerm term = new SubjectTerm("budget");
    when(folder.search(term)).thenReturn(matches);

    assertSame(matches, EmailBoxService.searchFolder(folder, term, null));
    verify(folder, never()).doCommand(any());
  }

  /**
   * Criteria with a query only.
   *
   * @param query the query
   * @return the criteria
   */
  private static EmailSearchCriteria criteria(String query) {
    EmailSearchCriteria criteria = new EmailSearchCriteria();
    criteria.setQuery(query);
    return criteria;
  }

  /**
   * A mocked IMAP folder whose protocol commands run on the given protocol, a
   * {@link ProtocolException} wrapped in a {@link MessagingException} as
   * {@code IMAPFolder.doCommand} does.
   *
   * @param protocol the protocol
   * @return the folder
   * @throws MessagingException never, on a mock
   */
  private static IMAPFolder folderOn(IMAPProtocol protocol) throws MessagingException {
    IMAPFolder folder = mock(IMAPFolder.class);
    when(folder.doCommand(any())).thenAnswer(invocation -> {
      try {
        return ((ProtocolCommand) invocation.getArgument(0)).doCommand(protocol);
      } catch (ProtocolException e) {
        throw new MessagingException(e.getMessage(), e);
      }
    });
    return folder;
  }

  /**
   * A mocked message with a message number.
   *
   * @param number its number
   * @return the message
   */
  private static Message numbered(int number) {
    Message message = mock(Message.class);
    when(message.getMessageNumber()).thenReturn(number);
    return message;
  }

  /**
   * Writes a search term the way JavaMail sends it, after {@code SEARCH}, on a session
   * that enabled UTF-8: through {@link SearchSequence} and the protocol's own output.
   *
   * @param term the term
   * @return the command's arguments, as sent
   * @throws Exception when the term cannot be written
   */
  private static byte[] imapSearch(SearchTerm term) throws Exception {
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    Utf8Protocol protocol = new Utf8Protocol(new PrintStream(wire, true, StandardCharsets.US_ASCII));
    new SearchSequence().generateSequence(term, null).write(protocol);
    protocol.flush();
    return wire.toByteArray();
  }

  /**
   * How many times a byte sequence occurs in another.
   *
   * @param data the bytes searched
   * @param part the sequence
   * @return its number of occurrences
   */
  private static int occurrences(byte[] data, byte[] part) {
    int count = 0;
    for (int i = 0; i + part.length <= data.length; i++) {
      int j = 0;
      while (j < part.length && data[i + j] == part[j]) {
        j++;
      }
      if (j == part.length) {
        count++;
      }
    }
    return count;
  }

  /**
   * A protocol on no connection that reports UTF-8 as enabled, as JavaMail does after
   * {@code ENABLE UTF8=ACCEPT}, whose output is the stream it is given.
   */
  private static final class Utf8Protocol extends Protocol {

    /**
     * Opens the protocol on an output stream.
     *
     * @param out where the command is written
     * @throws IOException never, on these streams
     */
    Utf8Protocol(PrintStream out) throws IOException {
      super(new ByteArrayInputStream(new byte[0]), out, new Properties(), false);
    }

    /**
     * Reports UTF-8 as enabled.
     *
     * @return true
     */
    @Override
    public boolean supportsUtf8() {
      return true;
    }

    /**
     * Flushes what was written to the output stream.
     *
     * @throws IOException never, on these streams
     */
    void flush() throws IOException {
      getOutputStream().flush();
    }
  }
}
