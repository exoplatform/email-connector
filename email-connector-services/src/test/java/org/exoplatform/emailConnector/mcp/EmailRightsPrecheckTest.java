/*
 * Copyright (C) 2027 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.mcp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MailFolderList;
import org.exoplatform.emailConnector.model.MailFolderView;
import org.exoplatform.emailConnector.model.MailboxRights;
import org.exoplatform.emailConnector.model.SharedMailboxEntry;
import org.exoplatform.emailConnector.service.EmailBoxService;
import org.exoplatform.emailConnector.service.EmailDelegationService;

import io.meeds.mcp.server.util.McpToolRights;

/** The check of an email's deletion or archiving, and of a draft's deletion, before its card (EXO-98516). */
@ExtendWith(MockitoExtension.class)
class EmailRightsPrecheckTest {

  private static final String    MARY    = "mary";

  private static final String    DELETE  = "delete_email";

  private static final String    ARCHIVE = "archive_email";

  private static final String    DRAFT   = "delete_email_draft";

  private static final String    SALES   = "sales@acme.com";

  private static final String    INBOX   = "CUSTOM:1";

  private static final Map<String, Object> SHARED = Map.of("mailbox", SALES, "emailIds", List.of(7));

  @Mock
  private EmailBoxService        emailBoxService;

  @Mock
  private EmailDelegationService emailDelegationService;

  @InjectMocks
  private EmailRightsPrecheck    precheck;

  /**
   * Mary has email 7 in her own inbox and in a mailbox shared with her, which has
   * a Trash and an Archive.
   *
   * @throws Exception never
   */
  @BeforeEach
  void setUp() throws Exception {
    Email shared = email("Order", "Paul", 2000L);
    shared.setFolder(INBOX);
    SharedMailboxEntry share = mock(SharedMailboxEntry.class);
    lenient().when(share.delegationId()).thenReturn(3L);
    lenient().when(share.folderKey()).thenReturn(INBOX);
    lenient().when(share.ownerMailbox()).thenReturn(SALES);
    lenient().when(emailDelegationService.getSharedMailbox(anyString(), anyString())).thenThrow(new ObjectNotFoundException("none"));
    lenient().doReturn(share).when(emailDelegationService).getSharedMailbox(MARY, SALES);
    lenient().when(emailDelegationService.roleFolderKey(MARY, 3L, FolderRole.TRASH)).thenReturn("CUSTOM:2");
    lenient().when(emailDelegationService.roleFolderKey(MARY, 3L, FolderRole.ARCHIVE)).thenReturn("CUSTOM:4");
    lenient().when(emailBoxService.getOwnMailboxEmailById(7L, MARY)).thenReturn(email("Invoice", "Anna", 1000L));
    lenient().when(emailBoxService.getSharedMailboxEmailById(7L, MARY, 3L)).thenReturn(shared);
  }

  /** The three tools, and no other. */
  @Test
  void checksTheRightsOfItsTools() {
    List.of(DELETE, ARCHIVE, DRAFT).forEach(tool -> assertTrue(precheck.supports(tool) && precheck.checksRights(tool)));
    assertFalse(precheck.supports("send_email_draft"));
    assertFalse(precheck.supports(null));
  }

  /**
   * @param tool an action on the user's own emails: nothing to refuse, and no
   *          shared mailbox is read
   */
  @ParameterizedTest
  @ValueSource(strings = { DELETE, ARCHIVE })
  void letsTheOwnerAct(String tool) {
    assertDoesNotThrow(() -> precheck.check(tool, Map.of("emailIds", List.of(7)), MARY));
    assertDoesNotThrow(() -> precheck.check(tool, Map.of("mailRemoteIds", List.of(12)), MARY));
    verify(emailDelegationService, never()).roleFolderKey(any(), anyLong(), any());
  }

  /**
   * @param tool an action on an email that is gone or someone else's, the
   *          others being there
   */
  @ParameterizedTest
  @ValueSource(strings = { DELETE, ARCHIVE })
  void anEmailThatCantBeSeenIsNotFound(String tool) {
    assertRefused(McpToolRights.NOT_FOUND, tool, Map.of("emailIds", List.of(7, 8)));
    assertRefused(McpToolRights.NOT_FOUND, tool, Map.of("mailbox", SALES, "emailIds", List.of(8)));
    assertRefused(McpToolRights.NOT_FOUND, tool, Map.of("mailbox", "other@acme.com", "emailIds", List.of(7)));
  }

  /**
   * What the tool refuses for what it names is refused before the card: an email
   * outside the inbox or not on the mail server, numbers that name other emails.
   *
   * @param tool an action on emails
   * @throws Exception never
   */
  @ParameterizedTest
  @ValueSource(strings = { DELETE, ARCHIVE })
  void whatTheToolWouldRefuseIsNeverAsked(String tool) throws Exception {
    Email sent = email("Sent", "Mary", 1000L);
    sent.setFolder(MailFolder.SENT);
    lenient().when(emailBoxService.getOwnMailboxEmailById(9L, MARY)).thenReturn(sent);
    assertRefusedWith("not in the inbox", tool, Map.of("emailIds", List.of(7, 9)));
    lenient().when(emailBoxService.getSharedMailboxEmailById(9L, MARY, 3L)).thenReturn(email("Own inbox", "Paul", 2000L));
    assertRefusedWith("not in the inbox", tool, Map.of("mailbox", SALES, "emailIds", List.of(9)));
    sent.setMailRemoteId(null);
    assertRefusedWith("not on the mail server", tool, Map.of("emailIds", List.of(9)));
    assertRefusedWith("do not name the same mails", tool, Map.of("emailIds", List.of(7), "mailRemoteIds", List.of(13)));
    assertDoesNotThrow(() -> precheck.check(tool, Map.of("emailIds", List.of(7), "mailRemoteIds", List.of(12)), MARY));
    assertRefusedWith("must not contain a null", tool, Map.of("emailIds", Arrays.asList(7, null)));
    assertRefusedWith("In a shared mailbox", tool, Map.of("mailbox", SALES, "mailRemoteIds", List.of(12)));
  }

  /**
   * A draft the tool wouldn't delete is refused before the card: scheduled,
   * written in a shared mailbox, or not the one the call describes.
   *
   * @throws Exception never
   */
  @Test
  void aDraftTheToolWouldRefuseIsNeverAsked() throws Exception {
    Email draft = email("Plan", null, null);
    draft.setTo(List.of(recipient("Anna", "anna@acme.com")));
    lenient().when(emailBoxService.getDraft("d1", MARY)).thenReturn(draft);
    Map<String, Object> call = Map.of("draftId", "d1", "subject", "Plan", "to", List.of("Anna@acme.com"));
    assertDoesNotThrow(() -> precheck.check(DRAFT, call, MARY));
    assertRefusedWith("must be the draft's own", DRAFT, Map.of("draftId", "d1", "subject", "Other", "to", List.of("anna@acme.com")));
    assertRefusedWith("must be the draft's own", DRAFT, Map.of("draftId", "d1", "subject", "Plan"));
    assertRefusedWith("bare addresses", DRAFT, Map.of("draftId", "d1", "subject", "Plan", "to", List.of("Anna <anna@acme.com>")));
    draft.setScheduled(true);
    assertRefusedWith("scheduled to be sent", DRAFT, call);
    draft.setScheduled(false);
    draft.setSendDelegationId(3L);
    assertRefusedWith("mailbox shared with you", DRAFT, call);
  }

  /**
   * @param right each right that taking an email out of the shared inbox needs
   * @throws Exception never
   */
  @ParameterizedTest
  @ValueSource(chars = { MailboxRights.DELETE_MESSAGES, MailboxRights.EXPUNGE })
  void aMissingRightOnTheSharedInboxNamesItsOwner(char right) throws Exception {
    assertDoesNotThrow(() -> precheck.check(DELETE, SHARED, MARY));
    lenient().doThrow(new MailboxRightMissingException(right)).when(emailDelegationService).checkRight(MARY, INBOX, right);
    assertRefused(McpToolRights.notAllowed("delete emails in this mailbox", "Its owner").getMessage(), DELETE, SHARED);
    assertRefused(McpToolRights.notAllowed("archive emails in this mailbox", "Its owner").getMessage(), ARCHIVE, SHARED);
  }

  /**
   * Each action needs the right to put emails in its own destination only.
   *
   * @throws Exception never
   */
  @Test
  void aMissingRightOnTheDestinationIsRefused() throws Exception {
    lenient().doThrow(new MailboxRightMissingException(MailboxRights.INSERT)).when(emailDelegationService)
                                                                  .checkRight(MARY, "CUSTOM:2", MailboxRights.INSERT);
    assertRefused(McpToolRights.notAllowed("delete emails in this mailbox", "Its owner").getMessage(), DELETE, SHARED);
    assertDoesNotThrow(() -> precheck.check(ARCHIVE, SHARED, MARY));
  }

  /**
   * A share that ended in between is as one that never was.
   *
   * @throws Exception never
   */
  @Test
  void anEndedShareIsNotFound() throws Exception {
    lenient().doThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED)).when(emailDelegationService)
                                                                              .checkRight(eq(MARY), eq(INBOX), any(char.class));
    assertRefused(McpToolRights.NOT_FOUND, DELETE, SHARED);
  }

  /** A shared mailbox with no Trash refuses a deletion, and one with no Archive an archiving. */
  @Test
  void aSharedMailboxWithoutTheFolderIsRefused() {
    lenient().when(emailDelegationService.roleFolderKey(MARY, 3L, FolderRole.TRASH)).thenReturn(null);
    assertRefused(EmailRightsPrecheck.MSG_NO_TRASH, DELETE, SHARED);
    assertDoesNotThrow(() -> precheck.check(ARCHIVE, SHARED, MARY));
    lenient().when(emailDelegationService.roleFolderKey(MARY, 3L, FolderRole.ARCHIVE)).thenReturn(null);
    assertRefused(EmailRightsPrecheck.MSG_NO_ARCHIVE, ARCHIVE, SHARED);
  }

  /**
   * A draft is its author's alone; a call with no draft is left to the tool.
   *
   * @throws Exception never
   */
  @Test
  void aDraftIsItsAuthorsAlone() throws Exception {
    Email draft = email("Plan", null, null);
    draft.setTo(List.of(recipient("Anna", "anna@acme.com"), recipient(null, "paul@acme.com")));
    draft.setBcc(List.of(recipient("Zoe", "zoe@acme.com")));
    lenient().when(emailBoxService.getDraft("d1", MARY)).thenReturn(draft);
    assertDoesNotThrow(() -> precheck.check(DRAFT,
                                            Map.of("draftId", " d1 ", "subject", "Plan", "to", List.of("anna@acme.com", "paul@acme.com")),
                                            MARY));
    assertDoesNotThrow(() -> precheck.check(DRAFT, Map.of(), MARY));
    assertRefused(McpToolRights.NOT_FOUND, DRAFT, Map.of("draftId", "d2"));
    assertEquals(Map.of("subject", "Plan", "recipients", "Anna\npaul@acme.com\nZoe"),
                 precheck.getFacts(DRAFT, Map.of("draftId", "d1"), MARY));
    assertNull(precheck.getFacts(DRAFT, Map.of("draftId", "d1"), "john"));
    lenient().when(emailBoxService.getDraft("d1", MARY)).thenThrow(new IllegalAccessException());
    assertRefused(McpToolRights.NOT_FOUND, DRAFT, Map.of("draftId", "d1"));
  }

  /**
   * The card names each email once, and says whether a Trash is known.
   *
   * @throws Exception never
   */
  @Test
  void namesTheUsersOwnEmails() throws Exception {
    Email other = email(null, null, null);
    other.setSender(new EmailSender());
    other.getSender().setAddress("paul@acme.com");
    lenient().when(emailBoxService.getEmailByMailRemoteIdAndUserId(12L, MARY, MailFolder.INBOX, false, false, false, false)).thenReturn(other);
    folders(MailFolder.INBOX, MailFolder.TRASH);
    assertEquals(Map.of("count", "1", "1.subject", "Invoice", "1.sender", "Anna", "1.date", "1000", "trash", "true"),
                 precheck.getFacts(DELETE, Map.of("emailIds", List.of(7, 7L, "7")), MARY));
    folders(MailFolder.INBOX);
    assertEquals(Map.of("count", "1", "1.subject", "", "1.sender", "paul@acme.com", "trash", "false"),
                 precheck.getFacts(DELETE, Map.of("mailRemoteIds", List.of(12)), MARY));
    assertEquals(Map.of("count", "1", "1.subject", "Invoice", "1.sender", "Anna", "1.date", "1000"),
                 precheck.getFacts(ARCHIVE, Map.of("emailIds", List.of(7)), MARY));
  }

  /**
   * In a shared mailbox, its own emails, and its address; its Trash is checked
   * before the card. A number of the user's own inbox names nothing there.
   *
   * @throws Exception never
   */
  @Test
  void namesTheEmailsOfASharedMailbox() throws Exception {
    lenient().when(emailBoxService.getEmailByMailRemoteIdAndUserId(12L, MARY, MailFolder.INBOX, false, false, false, false))
             .thenReturn(email("Invoice", "Anna", 1000L));
    assertEquals(Map.of("count", "1", "1.subject", "Order", "1.sender", "Paul", "1.date", "2000", "mailbox", SALES, "trash", "true"),
                 precheck.getFacts(DELETE, SHARED, MARY));
    assertNull(precheck.getFacts(DELETE, Map.of("mailbox", SALES, "mailRemoteIds", List.of(12)), MARY));
  }

  /**
   * One email that can't be read, or too many of them: none is named.
   *
   * @throws Exception never
   */
  @Test
  void namesAllOfThemOrNone() throws Exception {
    assertNull(precheck.getFacts(ARCHIVE, Map.of("emailIds", List.of(7, 8)), MARY));
    assertNull(precheck.getFacts(ARCHIVE, Map.of("emailIds", List.of(7)), "john"));
    assertNull(precheck.getFacts(ARCHIVE, Map.of(), MARY));
    lenient().when(emailBoxService.getOwnMailboxEmailById(anyLong(), eq(MARY))).thenReturn(email("Invoice", "Anna", 1000L));
    assertEquals("50", precheck.getFacts(ARCHIVE, Map.of("emailIds", LongStream.rangeClosed(1, 50).boxed().toList()), MARY).get("count"));
    assertNull(precheck.getFacts(ARCHIVE, Map.of("emailIds", LongStream.rangeClosed(1, 51).boxed().toList()), MARY));
  }

  /**
   * @param part a part of the text the assistant reads
   * @param tool the tool
   * @param arguments its call
   */
  private void assertRefusedWith(String part, String tool, Map<String, Object> arguments) {
    String text = assertThrows(IllegalArgumentException.class, () -> precheck.check(tool, arguments, MARY)).getMessage();
    assertTrue(text.contains(part), text);
  }

  /**
   * @param expected the text the assistant reads
   * @param tool the tool
   * @param arguments its call
   */
  private void assertRefused(String expected, String tool, Map<String, Object> arguments) {
    assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> precheck.check(tool, arguments, MARY)).getMessage());
  }

  /**
   * @param keys the folders Mary's own mailbox is known to have
   * @throws Exception never
   */
  private void folders(String... keys) throws Exception {
    MailFolderList folders = mock(MailFolderList.class);
    List<MailFolderView> views = List.of(keys).stream().map(key -> {
      MailFolderView view = new MailFolderView();
      view.setKey(key);
      return view;
    }).toList();
    lenient().when(folders.getFolders()).thenReturn(views);
    lenient().when(emailBoxService.getFolders(MARY, false)).thenReturn(folders);
  }

  private static Email email(String subject, String sender, Long date) {
    Email email = new Email();
    email.setSubject(subject);
    if (sender != null) {
      EmailSender from = new EmailSender();
      from.setName(sender);
      from.setAddress("someone@acme.com");
      email.setSender(from);
    }
    email.setMailRemoteId(12L);
    email.setFolder(MailFolder.INBOX);
    email.setReceivedDate(date == null ? null : new Date(date));
    return email;
  }

  private static EmailRecipient recipient(String name, String address) {
    EmailRecipient recipient = new EmailRecipient();
    recipient.setName(name);
    recipient.setAddress(address);
    return recipient;
  }

}
