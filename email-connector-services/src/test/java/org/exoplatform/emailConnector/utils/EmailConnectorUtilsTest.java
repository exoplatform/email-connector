/**
 * Copyright (C) 2025 eXo Platform SAS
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Properties;

import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.emailConnector.model.EmailContent;

import lombok.SneakyThrows;

@ExtendWith(MockitoExtension.class)
public class EmailConnectorUtilsTest {

  /**
   * A message whose envelope the server cannot return gets an empty content: the
   * warning written for it reads nothing from it, so the method keeps its "never
   * throws, never null" contract (EXO-97859). Killed by a warning that reads the
   * message's subject again.
   */
  @Test
  @SneakyThrows
  public void getMessageContentOfAMessageWhoseEnvelopeCannotBeLoaded() {
    Message unreadable = mock(Message.class, invocation -> {
      if (Arrays.asList(invocation.getMethod().getExceptionTypes()).contains(MessagingException.class)) {
        throw new MessagingException("Failed to load IMAP envelope");
      }
      return Answers.RETURNS_DEFAULTS.answer(invocation);
    });
    EmailContent content = assertDoesNotThrow(() -> EmailConnectorUtils.getMessageContent(4L, unreadable));
    assertEquals("", content.getBody());
  }

  @Test
  @SneakyThrows
  public void getMessageContent() {
    Message message = mock(Message.class);
    when(message.isMimeType("text/*")).thenReturn(true);
    when(message.getContent()).thenReturn("test message");
    EmailContent emailContent = EmailConnectorUtils.getMessageContent(1L, message);
    assertEquals("test message", emailContent.getBody());
    assertFalse(emailContent.isHtml());
    when(message.isMimeType("text/*")).thenReturn(false);
    MimeMultipart mimeMultipart = mock(MimeMultipart.class);
    when(message.getContent()).thenReturn(mimeMultipart);
    when(mimeMultipart.getCount()).thenReturn(1);
    BodyPart bodyPart =  mock(BodyPart.class);
    when(mimeMultipart.getBodyPart(0)).thenReturn(bodyPart);
    when(bodyPart.isMimeType("text/html")).thenReturn(true);
    when(bodyPart.getContent()).thenReturn("<span>test message</span>");
    emailContent = EmailConnectorUtils.getMessageContent(1L, message);
    assertEquals("<span>test message</span>", emailContent.getBody());
    when(bodyPart.isMimeType("text/html")).thenReturn(false);
    when(bodyPart.isMimeType("text/plain")).thenReturn(true);
    when(bodyPart.getContent()).thenReturn("test message");
    emailContent = EmailConnectorUtils.getMessageContent(1L, message);
    assertEquals("test message", emailContent.getBody());
  }

  /**
   * A single-part text/plain message: the body is the text, and it says so.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void plainTextMessageIsNotHtml() throws Exception {
    MimeMessage message = textMessage("Hi,\n\nSee you Monday.\n\n-- \nBob", "plain");
    EmailContent content = EmailConnectorUtils.getMessageContent(1L, message);
    assertEquals("Hi,\n\nSee you Monday.\n\n-- \nBob", content.getBody());
    assertFalse(content.isHtml());
  }

  /**
   * A single-part text/html message.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void htmlMessageIsHtml() throws Exception {
    MimeMessage message = textMessage("<div dir=\"ltr\">Hello</div>", "html");
    EmailContent content = EmailConnectorUtils.getMessageContent(1L, message);
    assertEquals("<div dir=\"ltr\">Hello</div>", content.getBody());
    assertTrue(content.isHtml());
  }

  /**
   * The everyday multipart/alternative: both alternatives are offered, the HTML one is
   * the one to show, and nothing of the plain-text one leaks into the body.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void alternativeKeepsTheHtmlPartAndSaysSo() throws Exception {
    MimeMultipart alternative = multipart("alternative", part("plain version", "plain"), part("<p>html version</p>", "html"));
    EmailContent content = EmailConnectorUtils.getMessageContent(1L, message(alternative));
    assertEquals("<p>html version</p>", content.getBody());
    assertTrue(content.isHtml());
  }

  /**
   * The same alternative one level down, under a multipart/mixed — what a message with
   * an attachment looks like. The recursion used to return the assembled body unflagged,
   * so the caller was told this was plain text.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void nestedAlternativeUnderMixedIsStillHtml() throws Exception {
    MimeBodyPart alternativePart = new MimeBodyPart();
    alternativePart.setContent(multipart("alternative", part("plain version", "plain"), part("<p>html version</p>", "html")));
    EmailContent content = EmailConnectorUtils.getMessageContent(1L, message(multipart("mixed", alternativePart)));
    assertEquals("<p>html version</p>", content.getBody());
    assertTrue(content.isHtml());
  }

  /**
   * The shape that made the reader show the message twice: a multipart/alternative whose
   * rich branch is a multipart/related (the wrapper a mail with inline images arrives in).
   * The nested branch came back unflagged, so it was filed as a second plain-text
   * alternative and appended to the first — the reader was handed the plain-text version
   * immediately followed by the HTML one.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void relatedBranchOfAnAlternativeDoesNotGetAppendedToThePlainText() throws Exception {
    MimeBodyPart relatedPart = new MimeBodyPart();
    relatedPart.setContent(multipart("related", part("<p>html version</p>", "html")));
    EmailContent content = EmailConnectorUtils.getMessageContent(1L,
                                                                message(multipart("alternative",
                                                                                  part("plain version", "plain"),
                                                                                  relatedPart)));
    assertEquals("<p>html version</p>", content.getBody());
    assertTrue(content.isHtml());
  }

  /**
   * A message offering only the plain-text alternative keeps saying it is plain text.
   *
   * @throws Exception when the message cannot be assembled
   */
  @Test
  public void alternativeWithoutAnHtmlPartStaysPlainText() throws Exception {
    EmailContent content = EmailConnectorUtils.getMessageContent(1L, message(multipart("alternative", part("only text", "plain"))));
    assertEquals("only text", content.getBody());
    assertFalse(content.isHtml());
  }

  /**
   * The legacy fallback, over the cases the browser used to decide in front of the
   * reader. It has to answer them the same way, since it is what rows cached before the
   * column existed are rendered from.
   */
  @Test
  public void looksLikeHtmlAnswersTheSniffCasesTheBrowserUsedTo() {
    // Plain text, whatever angle brackets it happens to contain.
    assertFalse(EmailConnectorUtils.looksLikeHtml("Hello,\n\nLine two\n  indented\n\n-- \nBob"));
    assertFalse(EmailConnectorUtils.looksLikeHtml("if a < b then stop\nand c > d"));
    assertFalse(EmailConnectorUtils.looksLikeHtml("Write to me <bob@example.com>\nthanks"));
    assertFalse(EmailConnectorUtils.looksLikeHtml("Yes.\n\n> On Monday you wrote:\n> the old text\n> more"));
    // A tag no HTML vocabulary knows is not markup either -- Word's <o:p> among them.
    assertFalse(EmailConnectorUtils.looksLikeHtml("<o:p></o:p>"));
    assertFalse(EmailConnectorUtils.looksLikeHtml(""));
    assertFalse(EmailConnectorUtils.looksLikeHtml(null));
    // Markup, down to a single tag.
    assertTrue(EmailConnectorUtils.looksLikeHtml("<p>Hello</p><p>World</p>"));
    assertTrue(EmailConnectorUtils.looksLikeHtml("Hello<br>World"));
    assertTrue(EmailConnectorUtils.looksLikeHtml("<div dir=\"ltr\">Hi there</div>"));
    // Somebody typing a tag name into a plain-text mail reads as HTML, here as in every
    // mail client: the safe direction to be wrong in, since it renders as it always did.
    assertTrue(EmailConnectorUtils.looksLikeHtml("The tag <script>alert(1)</script> is text here"));
  }

  /**
   * Builds a real single-part text MIME message.
   *
   * @param body the message's text
   * @param subtype the text subtype (plain or html)
   * @return a saved message ready to be read back
   * @throws Exception when the message cannot be assembled
   */
  private MimeMessage textMessage(String body, String subtype) throws Exception {
    MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
    message.setText(body, "UTF-8", subtype);
    message.saveChanges();
    return message;
  }

  /**
   * Builds a real multipart MIME message.
   *
   * @param multipart the message's content
   * @return a saved message ready to be read back
   * @throws Exception when the message cannot be assembled
   */
  private MimeMessage message(MimeMultipart multipart) throws Exception {
    MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
    message.setContent(multipart);
    message.saveChanges();
    return message;
  }

  /**
   * Builds a real multipart of the given subtype.
   *
   * @param subtype the multipart subtype (alternative, mixed, related)
   * @param parts the parts, in order
   * @return the assembled multipart
   * @throws Exception when a part cannot be added
   */
  private MimeMultipart multipart(String subtype, MimeBodyPart... parts) throws Exception {
    MimeMultipart multipart = new MimeMultipart(subtype);
    for (MimeBodyPart part : parts) {
      multipart.addBodyPart(part);
    }
    return multipart;
  }

  /**
   * Builds a real text body part.
   *
   * @param body the part's text
   * @param subtype the text subtype (plain or html)
   * @return the assembled part
   * @throws Exception when the part cannot be written
   */
  private MimeBodyPart part(String body, String subtype) throws Exception {
    MimeBodyPart part = new MimeBodyPart();
    part.setText(body, "UTF-8", subtype);
    return part;
  }

  @Test
  void canonicalConnectorIdIsTheNumbersDecimalString() {
    assertEquals("7", EmailConnectorUtils.canonicalConnectorId("+7"));
    assertEquals("7", EmailConnectorUtils.canonicalConnectorId("007"));
    assertEquals("7", EmailConnectorUtils.canonicalConnectorId("7"));
    assertNull(EmailConnectorUtils.canonicalConnectorId(" "));
    assertNull(EmailConnectorUtils.canonicalConnectorId("7a"));
    assertNull(EmailConnectorUtils.canonicalConnectorId("99999999999999999999"));
  }

  /**
   * A message with no From has no author, whatever its Sender: javax.mail's
   * {@code getFrom()} answers the Sender there, which is what the sync used to store as
   * the author, so a forged Sender borrowed the name and the trust of the person it
   * named. A real message parsed from its bytes, since a mock of {@code getFrom()} is
   * the defect's own answer.
   *
   * @throws Exception when the message cannot be built
   */
  @Test
  void aMessageWithNoFromHasNoAuthorWhateverItsSender() throws Exception {
    MimeMessage message = parsed("Sender: Trusted <trusted@example.com>\r\nSubject: hello\r\n\r\nbody");

    assertEquals("trusted@example.com",
                 ((InternetAddress) message.getFrom()[0]).getAddress(),
                 "the premise: javax.mail answers the Sender when there is no From");
    assertEquals(0, EmailConnectorUtils.fromAddresses(message).length);
  }

  /**
   * The From header's addresses are the author, in the order written, with the display
   * name decoded, and the Sender beside them is not one.
   *
   * @throws Exception when the message cannot be built
   */
  @Test
  void theAuthorsOfAMessageAreItsFromAddressesAlone() throws Exception {
    MimeMessage message = parsed("From: =?UTF-8?Q?Andr=C3=A9?= <andre@example.com>, bob@example.com\r\n"
        + "Sender: trusted@example.com\r\nSubject: hello\r\n\r\nbody");

    Address[] from = EmailConnectorUtils.fromAddresses(message);

    assertEquals(2, from.length);
    assertEquals("andre@example.com", ((InternetAddress) from[0]).getAddress());
    assertEquals("Andr\u00e9", ((InternetAddress) from[0]).getPersonal());
    assertEquals("bob@example.com", ((InternetAddress) from[1]).getAddress());
    assertEquals("Andr\u00e9", EmailConnectorUtils.getEmailSender(from[0], false).getName());
  }

  /**
   * A From that is blank, or that holds no address, names no author either: it does not
   * fall back on the Sender (IMAP's {@code getFrom()} does, on an empty From too).
   *
   * @throws Exception when the message cannot be built
   */
  @Test
  void aBlankFromNeverFallsBackOnTheSender() throws Exception {
    assertEquals(0, EmailConnectorUtils.fromAddresses(parsed("From: \r\nSender: trusted@example.com\r\n\r\nbody")).length, "blank");
    assertEquals(0, EmailConnectorUtils.fromAddresses(parsed("Subject: nothing\r\n\r\nbody")).length, "no header at all");
    assertEquals(0,
                 EmailConnectorUtils.fromAddresses(parsed("From: <>\r\nSender: trusted@example.com\r\n\r\nbody")).length,
                 "an empty address names nobody");
  }

  /**
   * A From that cannot be parsed has no author, whatever its Sender: the parse is
   * strict, so an unbalanced quote or bracket or a missing local name is no address,
   * and raises no exception for the sender's own content.
   *
   * @throws Exception when the message cannot be built
   */
  @Test
  void aFromThatCannotBeParsedHasNoAuthor() throws Exception {
    for (String from : new String[] { "\"unterminated <a@b.example", "Calendar <calendar@google.com", "Foo <a@b>>", "x@y, <", "@b" }) {
      assertEquals(0,
                   EmailConnectorUtils.fromAddresses(parsed("From: " + from + "\r\nSender: trusted@example.com\r\n\r\nbody")).length,
                   from);
    }
  }

  /**
   * The forms a From is written in still parse under the strict reading: a quoted
   * name holding a comma, an RFC 2047 encoded name, a name in a comment, a bare
   * address and a list; an unquoted comma in a display name reads as two addresses.
   *
   * @throws Exception when the message cannot be built
   */
  @Test
  void theFormsAFromIsWrittenInStillParse() throws Exception {
    Address[] quoted = EmailConnectorUtils.fromAddresses(parsed("From: \"Doe, John\" <j@x.com>\r\n\r\nbody"));
    assertEquals(1, quoted.length);
    assertEquals("j@x.com", ((InternetAddress) quoted[0]).getAddress());
    assertEquals("Doe, John", ((InternetAddress) quoted[0]).getPersonal());

    Address[] encoded = EmailConnectorUtils.fromAddresses(parsed("From: =?UTF-8?B?w4lyaWM=?= <eric@example.com>\r\n\r\nbody"));
    assertEquals(1, encoded.length);
    assertEquals("eric@example.com", ((InternetAddress) encoded[0]).getAddress());
    assertEquals("\u00c9ric", ((InternetAddress) encoded[0]).getPersonal());

    Address[] commented = EmailConnectorUtils.fromAddresses(parsed("From: a@b.example (Name)\r\n\r\nbody"));
    assertEquals(1, commented.length);
    assertEquals("a@b.example", ((InternetAddress) commented[0]).getAddress());
    assertEquals("Name", ((InternetAddress) commented[0]).getPersonal());

    Address[] bare = EmailConnectorUtils.fromAddresses(parsed("From: alice@example.com\r\n\r\nbody"));
    assertEquals(1, bare.length);
    assertEquals("alice@example.com", ((InternetAddress) bare[0]).getAddress());

    Address[] unquotedComma = EmailConnectorUtils.fromAddresses(parsed("From: Doe, John <j@x.com>\r\n\r\nbody"));
    assertEquals(2, unquotedComma.length);
    assertEquals("Doe", ((InternetAddress) unquotedComma[0]).getAddress());
    assertEquals("j@x.com", ((InternetAddress) unquotedComma[1]).getAddress());
  }

  /**
   * A message parsed from its raw bytes, as the server hands it over.
   *
   * @param raw the message source
   * @return the message
   * @throws Exception when it cannot be parsed
   */
  private MimeMessage parsed(String raw) throws Exception {
    return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void sameConnectorMatchesByNumber() {
    assertTrue(EmailConnectorUtils.sameConnector("+7", 7L));
    assertTrue(EmailConnectorUtils.sameConnector("007", "7"));
    assertFalse(EmailConnectorUtils.sameConnector("8", 7L));
    assertFalse(EmailConnectorUtils.sameConnector(null, 7L));
    assertFalse(EmailConnectorUtils.sameConnector("7a", "7"));
    assertTrue(EmailConnectorUtils.sameConnector("7a", "7a"));
  }
}
