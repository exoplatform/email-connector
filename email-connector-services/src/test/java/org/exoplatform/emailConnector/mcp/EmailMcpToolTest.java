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
package org.exoplatform.emailConnector.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.method.MethodToolCallback;

import com.fasterxml.jackson.databind.ObjectMapper;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.constant.MessageKind;
import org.exoplatform.emailConnector.mcp.model.EmailAccountModel;
import org.exoplatform.emailConnector.mcp.model.EmailAttachmentModel;
import org.exoplatform.emailConnector.mcp.model.EmailModel;
import org.exoplatform.emailConnector.mcp.model.EmailPageModel;
import org.exoplatform.emailConnector.mcp.model.EmailSearchHitModel;
import org.exoplatform.emailConnector.mcp.model.EmailSearchResultsModel;
import org.exoplatform.emailConnector.mcp.model.EmailThreadMessageModel;
import org.exoplatform.emailConnector.model.ReadReceiptSettings;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailBox;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailSearchCriteria;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSearchResult;
import org.exoplatform.emailConnector.model.EmailSearchResultPage;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.OwnerCopy;
import org.exoplatform.emailConnector.model.SyncStatus;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.mcp.model.SharedMailboxModel;
import org.exoplatform.emailConnector.model.DelegationPreset;
import org.exoplatform.emailConnector.model.SharedMailboxEntry;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.exception.SendModeUnavailableException;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.model.SharedMailboxFolder;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.service.EmailBoxService;
import org.exoplatform.emailConnector.service.EmailDelegationService;
import org.exoplatform.emailConnector.service.EmailScheduledSendService;
import org.exoplatform.emailConnector.service.EmailSignatureService;
import org.exoplatform.emailConnector.service.ReadReceiptService;
import org.exoplatform.emailConnector.service.UserEmailSettingService;

import io.meeds.social.timezone.service.UserTimeZoneService;

class EmailMcpToolTest {

  private static final String     USERNAME  = "testuser1";

  private static final long       EMAIL_ID  = 42L;

  private static final long       REMOTE_ID = 777L;

  private EmailBoxService         emailBoxService;

  private UserEmailSettingService userEmailSettingService;

  private EmailDelegationService  emailDelegationService;

  private ReadReceiptService      readReceiptService;

  private EmailMcpTool            emailMcpTool;

  @BeforeEach
  void setUp() {
    emailBoxService = Mockito.mock(EmailBoxService.class);
    userEmailSettingService = Mockito.mock(UserEmailSettingService.class);
    emailDelegationService = Mockito.mock(EmailDelegationService.class);
    readReceiptService = Mockito.mock(ReadReceiptService.class);
    when(readReceiptService.getSettings(USERNAME)).thenReturn(new ReadReceiptSettings());
    emailMcpTool = new EmailMcpTool(emailBoxService,
                                    userEmailSettingService,
                                    emailDelegationService,
                                    readReceiptService,
                                    Mockito.mock(EmailSignatureService.class),
                                    Mockito.mock(EmailScheduledSendService.class),
                                    Mockito.mock(UserTimeZoneService.class)) {
      @Override
      public String getCurrentUserName() {
        return USERNAME;
      }
    };
  }

  private Email buildEmail(long id) {
    Email email = new Email();
    email.setId(id);
    email.setMailRemoteId(REMOTE_ID);
    email.setFolder(MailFolder.INBOX);
    email.setUserId(USERNAME);
    email.setUserEmail("testuser1@example.com");
    email.setSubject("Hello");
    email.setThreadId("thread-1");
    EmailContent content = new EmailContent();
    content.setBody("<p>Hello <b>world</b></p>");
    email.setContent(content);
    return email;
  }

  // --- get_email_by_id -----------------------------------------------------

  @Test
  void getEmailById() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(buildEmail(EMAIL_ID));

    EmailModel model = emailMcpTool.getEmailById(EMAIL_ID, null);

    assertNotNull(model);
    assertEquals(EMAIL_ID, model.getId());
    assertEquals("Hello", model.getSubject());
    // mailRemoteId is now surfaced so write tools can be chained
    assertEquals(REMOTE_ID, model.getMailRemoteId());
    // Body HTML is stripped down to plain text
    assertEquals("Hello world", model.getContent().getBody());
  }

  @Test
  void getEmailByIdNotFoundFails() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.getEmailById(EMAIL_ID, null));
  }

  /**
   * An id is guessable, and this one arrives from an agent rather than from a screen the
   * platform rendered. The read therefore has to be the owning one: another user's mail
   * is refused, not decorated with the caller's name and returned.
   */
  @Test
  void getEmailByIdRefusesSomebodyElsesEmail() throws Exception {
    // The owning lookup answers another user's row as no row (EXO-90555): the agent is
    // told "not found", never "not allowed", which would say the row exists.
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(null);
    ObjectNotFoundException refused = assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.getEmailById(EMAIL_ID, null));
    assertTrue(refused.getMessage().startsWith("No email with email_id " + EMAIL_ID + " in your mailbox."), refused.getMessage());
    verify(emailBoxService, never()).getEmailById(anyLong(), any());
  }

  /** A draft not on the server yet has no UID to act on, and is said to be one. */
  @Test
  void aDraftNotOnTheServerIsSaidToBeOne() throws Exception {
    Email draft = buildEmail(EMAIL_ID);
    draft.setMailRemoteId(null);
    when(emailBoxService.getOwnMailboxEmailById(EMAIL_ID, USERNAME)).thenReturn(draft);

    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("alice@example.com"), null));
    assertTrue(refused.getMessage().contains("is a draft that is not on the mail server yet"), refused.getMessage());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
  }

  /**
   * The conversation id the reader tool asks for has to come from somewhere, and this is
   * one of the three reads that carry it. It used to be dropped on the way out while the
   * conversation tool's description promised it (EXO-89372).
   */
  @Test
  void getEmailByIdCarriesTheThreadId() throws Exception {
    Email email = buildEmail(EMAIL_ID);
    email.setThreadId("thread-1");
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(email);

    EmailModel model = emailMcpTool.getEmailById(EMAIL_ID, null);

    assertEquals("thread-1", model.getThreadId());
    // And it must reach the agent under the name the tool definition promises.
    assertTrue(new ObjectMapper().writeValueAsString(model).contains("\"thread_id\":\"thread-1\""));
  }

  /**
   * EXO-91995: a bounce reaches the agent as {@code message_kind: bounce} with the
   * addresses it failed, under the names the tool definitions promise; an email whose
   * kind is unknown carries no message_kind at all, never "normal".
   */
  @Test
  void getEmailByIdSaysWhoWroteTheEmail() throws Exception {
    Email bounce = buildEmail(EMAIL_ID);
    bounce.setMessageKind(MessageKind.BOUNCE);
    bounce.setBouncedRecipients(List.of("gone@prospect.example"));
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(bounce);

    EmailModel model = emailMcpTool.getEmailById(EMAIL_ID, null);

    assertEquals("bounce", model.getMessageKind());
    String json = JsonMapper.builder().build().writeValueAsString(model);
    assertTrue(json.contains("\"message_kind\":\"bounce\""), json);
    assertTrue(json.contains("\"bounced_recipients\":[\"gone@prospect.example\"]"), json);

    Email unknown = buildEmail(EMAIL_ID);
    when(emailBoxService.getOwnMailboxEmailById(eq(EMAIL_ID), eq(USERNAME))).thenReturn(unknown);
    String unknownJson = JsonMapper.builder().build().writeValueAsString(emailMcpTool.getEmailById(EMAIL_ID, null));
    assertFalse(unknownJson.contains("message_kind"), unknownJson);
    assertFalse(unknownJson.contains("bounced_recipients"), unknownJson);
  }

  /** EXO-91995: a search hit and a message of a conversation say who wrote them too. */
  @Test
  void searchHitsAndConversationsSayWhoWroteTheEmail() throws Exception {
    EmailSearchResult hit = new EmailSearchResult(42L,
                                                  MailFolder.INBOX,
                                                  "Absence",
                                                  new EmailSender("Bob", "bob@prospect.example", null, null),
                                                  new Date(),
                                                  false,
                                                  false,
                                                  false,
                                                  null);
    hit.setMessageKind(MessageKind.AUTO_REPLY);
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq(MailFolder.INBOX), anyInt()))
                                                                                                                                  .thenReturn(new EmailSearchResultPage(List.of(hit),
                                                                                                                                                                        1));
    assertEquals("auto_reply", emailMcpTool.searchEmails("absence", null, null, null, null, null, null, null, null, null, null).getResults().get(0).getMessageKind());

    Email bounce = threadMessage("<dsn@mx>", "Mail Delivery System", "mailer-daemon@mx.example", "<p>failed</p>");
    bounce.setMessageKind(MessageKind.BOUNCE);
    bounce.setBouncedRecipients(List.of("gone@prospect.example"));
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(bounce));
    EmailThreadMessageModel message = emailMcpTool.getEmailThread("thread-1", null).get(0);
    assertEquals("bounce", message.getMessageKind());
    assertEquals(List.of("gone@prospect.example"), message.getBouncedRecipients());
  }

  // --- list_emails ---------------------------------------------------------

  @Test
  void listEmails() throws Exception {
    EmailBox emailBox = new EmailBox();
    emailBox.setEmails(List.of(buildEmail(1L), buildEmail(2L)));
    when(emailBoxService.getEmailBox(USERNAME, MailFolder.INBOX)).thenReturn(emailBox);

    List<EmailModel> emails = emailMcpTool.listEmails(null, null, null, null, null).getEmails();

    assertNotNull(emails);
    assertEquals(2, emails.size());
    assertEquals("Hello world", emails.get(0).getContent().getBody());
    // list_emails does not expose the user email address
    assertEquals(null, emails.get(0).getUserEmail());
    // but it does expose the conversation id, which is where get_email_thread's own
    // argument comes from
    assertEquals("thread-1", emails.get(0).getThreadId());
  }

  /**
   * A list is one page with the folder's count (EXO-94363): a limit above
   * {@link EmailMcpTool#MAX_LIST_LIMIT} is capped, the count is the folder's
   * after the unread filter, has_more says whether messages remain, and an
   * offset past the end gives an empty page with the count. Mutants: no cap;
   * the count taken from the page; has_more always false; the unread filter
   * left out of the count.
   *
   * @throws Exception never
   */
  @Test
  void aListIsOnePageWithItsTotal() throws Exception {
    List<Email> mirror = new java.util.ArrayList<>();
    for (long id = 1; id <= 80; id++) {
      Email email = buildEmail(id);
      email.setRead(id > 30);
      mirror.add(email);
    }
    EmailBox emailBox = new EmailBox();
    emailBox.setEmails(mirror);
    when(emailBoxService.getEmailBox(USERNAME, MailFolder.INBOX)).thenReturn(emailBox);

    EmailPageModel capped = emailMcpTool.listEmails(null, 500, null, null, null);
    assertEquals(50, EmailMcpTool.MAX_LIST_LIMIT);
    assertEquals(EmailMcpTool.MAX_LIST_LIMIT, capped.getEmails().size());
    assertEquals(EmailMcpTool.MAX_LIST_LIMIT, capped.getLimit());
    assertEquals(80, capped.getCount());
    assertTrue(capped.isHasMore());

    EmailPageModel byDefault = emailMcpTool.listEmails(null, null, null, null, null);
    assertEquals(10, byDefault.getEmails().size());
    assertEquals(80, byDefault.getCount());

    EmailPageModel unread = emailMcpTool.listEmails(20, 20, true, null, null);
    assertEquals(30, unread.getCount(), "the count is the unread messages'");
    assertEquals(10, unread.getEmails().size());
    assertEquals(21L, unread.getEmails().get(0).getId());
    assertFalse(unread.isHasMore(), "the last unread page");

    EmailPageModel past = emailMcpTool.listEmails(200, null, null, null, null);
    assertTrue(past.getEmails().isEmpty());
    assertEquals(80, past.getCount());
    assertFalse(past.isHasMore());

    EmailPageModel lastOne = emailMcpTool.listEmails(79, 0, null, null, null);
    assertEquals(1, lastOne.getEmails().size(), "a limit under 1 reads one message");
    assertFalse(lastOne.isHasMore());
  }

  /**
   * A listed body is its plain text cut at 1,500 characters and marked, as a
   * thread message's is (EXO-94363), on a copy: the message read keeps its
   * body for the next reader, and get_email_by_id still gives it whole.
   * Mutants: the body not cut; the cut made on the message read.
   *
   * @throws Exception never
   */
  @Test
  void aListedBodyIsCutAsInAThread() throws Exception {
    Email longOne = buildEmail(1L);
    String body = "word ".repeat(1000).trim();
    longOne.getContent().setBody("<p>" + body + "</p>");
    Email shortOne = buildEmail(2L);
    EmailBox emailBox = new EmailBox();
    emailBox.setEmails(List.of(longOne, shortOne));
    when(emailBoxService.getEmailBox(USERNAME, MailFolder.INBOX)).thenReturn(emailBox);

    List<EmailModel> listed = emailMcpTool.listEmails(null, null, null, null, null).getEmails();

    String cut = listed.get(0).getContent().getBody();
    assertEquals(1500 + "… [truncated]".length(), cut.length());
    assertTrue(cut.startsWith(body.substring(0, 1500)) && cut.endsWith("… [truncated]"), cut);
    assertEquals("Hello world", listed.get(1).getContent().getBody(), "a short body is whole");
    assertEquals(body, longOne.getContent().getBody(), "the message read keeps its whole body");
  }

  // --- get_my_email_account ------------------------------------------------

  @Test
  void getMyEmailAccountNeverExposesPassword() throws Exception {
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailConnectorId("1");
    setting.setEmailAddress("testuser1@example.com");
    setting.setEmailPassword("super-secret-password");
    setting.setEmailConnectorName("Gmail");
    setting.setEmailConnectorWebmailUrl("https://mail.example.com");
    setting.setEmailSyncStatus(SyncStatus.SUCCESS);
    setting.setConnected(true);
    when(userEmailSettingService.getUserEmailSetting(eq(USERNAME))).thenReturn(setting);

    EmailAccountModel account = emailMcpTool.getMyEmailAccount();

    assertNotNull(account);
    assertEquals("testuser1@example.com", account.getEmailAddress());
    assertEquals("Gmail", account.getConnectorName());
    assertEquals("SUCCESS", account.getSyncStatus());
    assertTrue(account.isConnected());
    // The serialized account must never carry the stored password
    String json = new ObjectMapper().writeValueAsString(account);
    assertFalse(json.contains("super-secret-password"), "Account payload must not leak the password");
    assertFalse(json.toLowerCase().contains("password"), "Account payload must not have any password field");
  }

  @Test
  void getMyEmailAccountFailsWhenNoAccountConnected() {
    when(userEmailSettingService.getUserEmailSetting(eq(USERNAME))).thenReturn(new UserEmailSetting());
    assertThrows(IllegalStateException.class, () -> emailMcpTool.getMyEmailAccount());
  }

  // --- search_emails -------------------------------------------------------

  /**
   * EXO-91675 -- every argument of the search reaches the service as one criterion: the
   * words of the body, the age window, the days of the range -- the last one included,
   * so the criteria stop before the day after it -- and the Message-ID, trimmed.
   */
  @Test
  void searchEmailsPassesTheBodyWordsTheDaysAndTheMessageIdAsCriteria() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq(MailFolder.ARCHIVE), anyInt()))
                                                                                                                      .thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                                                            0));

    emailMcpTool.searchEmails("offer", "carol", true, 3, "ARCHIVE", 5, null, "pricing", "2026-10-20", " 2026-10-21 ", " <d.1@acme.com> ");

    EmailSearchCriteria expected = queryCriteria("offer");
    expected.setFrom("carol");
    expected.setUnreadOnly(true);
    expected.setSinceDays(3);
    expected.setWords("pricing");
    expected.setAfter(LocalDate.of(2026, 10, 20));
    expected.setBefore(LocalDate.of(2026, 10, 22));
    expected.setMessageId("<d.1@acme.com>");
    verify(emailBoxService).searchEmails(USERNAME, expected, MailFolder.ARCHIVE, 5);

    // The last day of 9999 excludes nothing, and has no four-digit next day: no bound.
    emailMcpTool.searchEmails(null, null, null, null, "ARCHIVE", 5, null, "pricing", null, "9999-12-31", null);
    EmailSearchCriteria unbounded = new EmailSearchCriteria();
    unbounded.setWords("pricing");
    verify(emailBoxService).searchEmails(USERNAME, unbounded, MailFolder.ARCHIVE, 5);
  }

  /**
   * EXO-91675 -- a draft's message_id names a mail the user sent: SENT is searched when no
   * folder is named, the folder named otherwise, and INBOX stays the default of any other
   * search.
   */
  @Test
  void aMessageIdSearchesTheSentFolderUnlessAnotherIsNamed() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                    .thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                                          0));

    emailMcpTool.searchEmails(null, null, null, null, null, null, null, null, null, null, "<d.1@acme.com>");
    emailMcpTool.searchEmails(null, null, null, null, "inbox", null, null, null, null, null, "<d.1@acme.com>");
    emailMcpTool.searchEmails(null, null, null, null, null, null, null, "pricing", null, null, "  ");

    ArgumentCaptor<String> folders = ArgumentCaptor.forClass(String.class);
    verify(emailBoxService, times(3)).searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), folders.capture(), anyInt());
    assertEquals(List.of(MailFolder.SENT, MailFolder.INBOX, MailFolder.INBOX), folders.getAllValues(), "call by call");
  }

  /**
   * EXO-91675 -- a message_id with no @ is no Message-ID: an email_id passed in its place
   * is refused before the mailbox is searched, since the server's substring search would
   * match it against every id carrying its digits.
   */
  @Test
  void aMessageIdThatIsNoMessageIdIsRefusedBeforeTheSearch() throws Exception {
    IllegalArgumentException notAnId = assertThrows(IllegalArgumentException.class,
                                                    () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, null, null, null, " 42 "));
    assertTrue(notAnId.getMessage().startsWith("message_id must be the message_id a draft tool returned"), notAnId.getMessage());
    verify(emailBoxService, never()).searchEmails(any(), any(EmailSearchCriteria.class), any(), anyInt());
  }

  /**
   * EXO-91675 -- a day the model wrote wrong is refused in words naming the argument,
   * before the mailbox is searched, and a range the service refuses is said in words too.
   */
  @Test
  void aSearchDayThatIsNotOneIsRefusedInWords() throws Exception {
    IllegalArgumentException badSince = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, "x", "21/10/2026", null, null));
    assertTrue(badSince.getMessage().startsWith("since_date must be a day written yyyy-MM-dd"), badSince.getMessage());
    IllegalArgumentException badUntil = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, "x", null, "yesterday", null));
    assertTrue(badUntil.getMessage().startsWith("until_date must be a day written yyyy-MM-dd"), badUntil.getMessage());
    // A signed year parses as an ISO date, and its next day does not exist: refused as a
    // day, never a DateTimeException out of the range's last day.
    IllegalArgumentException farYear = assertThrows(IllegalArgumentException.class,
                                                    () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, "x", null, "+999999999-12-31", null));
    assertTrue(farYear.getMessage().startsWith("until_date must be a day written yyyy-MM-dd"), farYear.getMessage());
    verify(emailBoxService, never()).searchEmails(any(), any(EmailSearchCriteria.class), any(), anyInt());

    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                    .thenThrow(new IllegalArgumentException("emailConnector.search.invalidDateRange"));
    IllegalArgumentException reversed = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, null, "2026-10-21", "2026-10-19", null));
    assertEquals("until_date must be the same day as since_date or a later one.", reversed.getMessage());
    // Said of the day written, whichever bound it becomes: until_date's next day would be
    // 1900-01-01, which the service takes.
    IllegalArgumentException lastDayOf1899 = assertThrows(IllegalArgumentException.class,
                                                          () -> emailMcpTool.searchEmails(null, null, null, null, null, null, null, "x", null, "1899-12-31", null));
    assertEquals("until_date must be a day of a year from 1900 to 9999.", lastDayOf1899.getMessage());
  }

  @Test
  void searchEmailsAsksTheServerAndReportsTheTotal() throws Exception {
    EmailSearchResult hit = new EmailSearchResult(42L,
                                                  MailFolder.INBOX,
                                                  "Invoice due",
                                                  new EmailSender("Alice", "alice@example.com", null, null),
                                                  new Date(),
                                                  false,
                                                  true,
                                                  false,
                                                  null);
    // A second hit with starred and cached CROSSED the other way: the two booleans are
    // adjacent in both constructors, so a page where they agree would let a
    // transposition through unnoticed.
    EmailSearchResult cachedHit = new EmailSearchResult(43L,
                                                       MailFolder.INBOX,
                                                       "Receipt",
                                                       new EmailSender("Bob", "bob@example.com", null, null),
                                                       new Date(),
                                                       false,
                                                       false,
                                                       true,
                                                       null);
    when(emailBoxService.searchEmails(eq(USERNAME), eq(queryCriteria("invoice")), eq(MailFolder.INBOX), anyInt()))
                                                                                                                                 .thenReturn(new EmailSearchResultPage(List.of(hit,
                                                                                                                                                                               cachedHit),
                                                                                                                                                                       90));

    EmailSearchResultsModel results = emailMcpTool.searchEmails("invoice", null, null, null, null, null, null, null, null, null, null);

    // The count is what keeps the agent honest: it saw two of ninety.
    assertEquals(90, results.getTotalMatches());
    assertEquals(2, results.getResults().size());
    assertEquals(42L, results.getResults().get(0).getMailRemoteId());
    assertEquals("Invoice due", results.getResults().get(0).getSubject());
    // The favorite the server reported must reach the agent, not stop at the model —
    // here on a hit that is NOT cached, which is the case the whole flag exists for.
    assertTrue(results.getResults().get(0).isStarred());
    assertFalse(results.getResults().get(0).isCached());
    assertFalse(results.getResults().get(1).isStarred());
    assertTrue(results.getResults().get(1).isCached());
  }

  @Test
  void searchEmailsDefaultsToTheInboxAndUppercasesTheFolder() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq(MailFolder.ARCHIVE), anyInt()))
                                                                                                                        .thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                                                              0));

    emailMcpTool.searchEmails("invoice", null, null, null, "archive", null, null, null, null, null, null);

    verify(emailBoxService).searchEmails(eq(USERNAME), eq(queryCriteria("invoice")), eq(MailFolder.ARCHIVE), anyInt());
  }

  /**
   * A message code tells a model nothing about what to change: the refusal is said in words.
   */
  @Test
  void searchEmailsTranslatesAMessageCodeIntoSomethingAModelCanAct() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                       .thenThrow(new IllegalArgumentException("emailConnector.folder.notBrowsable"));

    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                                                   () -> emailMcpTool.searchEmails("invoice", null, null, null, "TRASH", null, null, null, null, null, null));
    assertEquals("folder must be one of INBOX, SENT or ARCHIVE.", thrown.getMessage());
  }

  /**
   * EXO-98432 -- with no criterion, blank ones and unread = false counting as none, the
   * search asks for the newest emails of the folder named, INBOX by default, and its answer
   * says that nothing was searched for; with a criterion it does neither.
   */
  @Test
  void aSearchWithNoCriterionAsksForTheNewestEmailsAndSaysSo() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt())).thenReturn(newestPage());
    EmailSearchCriteria newest = new EmailSearchCriteria();
    newest.setNewestWithoutCriterion(true);

    EmailSearchResultsModel none = emailMcpTool.searchEmails(null, null, null, null, "INBOX", 5, null, null, null, null, null);
    verify(emailBoxService).searchEmails(USERNAME, newest, MailFolder.INBOX, 5);
    assertEquals(EmailMcpTool.NO_CRITERION_NOTICE, none.getNotice());
    assertEquals(500, none.getTotalMatches());
    assertEquals(List.of("Lunch"), none.getResults().stream().map(EmailSearchHitModel::getSubject).toList());

    EmailSearchResultsModel blanks = emailMcpTool.searchEmails("", "", false, null, " sent ", 5, null, "", "", "", "");
    ArgumentCaptor<EmailSearchCriteria> blank = ArgumentCaptor.forClass(EmailSearchCriteria.class);
    verify(emailBoxService).searchEmails(eq(USERNAME), blank.capture(), eq(MailFolder.SENT), eq(5));
    assertTrue(blank.getValue().isNewestWithoutCriterion());
    assertFalse(blank.getValue().hasCriterion());
    assertEquals(EmailMcpTool.NO_CRITERION_NOTICE, blanks.getNotice());

    emailMcpTool.searchEmails(null, null, null, null, "archive", 5, null, null, null, null, null);
    verify(emailBoxService).searchEmails(USERNAME, newest, MailFolder.ARCHIVE, 5);

    EmailSearchResultsModel endless = emailMcpTool.searchEmails(null, null, null, null, "sent", 7, null, null, null, "9999-12-31", null);
    verify(emailBoxService).searchEmails(USERNAME, newest, MailFolder.SENT, 7);
    assertEquals(EmailMcpTool.NO_CRITERION_NOTICE, endless.getNotice(), "a last day that excludes nothing narrows nothing");

    EmailSearchResultsModel searched = emailMcpTool.searchEmails("lunch", null, null, null, null, 5, null, null, null, null, null);
    verify(emailBoxService).searchEmails(USERNAME, queryCriteria("lunch"), MailFolder.INBOX, 5);
    assertNull(searched.getNotice());
    assertFalse(new ObjectMapper().writeValueAsString(searched).contains("notice"), "absent from the answer of a search");
  }

  /**
   * EXO-98432 -- a criterion the tool does not declare is dropped by the binding of the
   * call's arguments before the tool runs: called as the model calls it, with
   * {@code {"subject":"invoice"}}, the search answers with the newest emails and with the
   * line saying that no criterion was received, so they are not taken for invoices.
   */
  @Test
  void anUnknownCriterionGetsTheNewestEmailsWithTheLineSayingNothingWasSearched() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq(MailFolder.INBOX), anyInt())).thenReturn(newestPage());
    Method method = Arrays.stream(EmailMcpTool.class.getMethods())
                          .filter(candidate -> "searchEmails".equals(candidate.getName()))
                          .findFirst()
                          .orElseThrow();
    MethodToolCallback searchEmails = MethodToolCallback.builder()
                                                        .toolDefinition(ToolDefinition.builder()
                                                                                      .name("search_emails")
                                                                                      .description("search")
                                                                                      .inputSchema("{\"type\":\"object\"}")
                                                                                      .build())
                                                        .toolMethod(method)
                                                        .toolObject(emailMcpTool)
                                                        .build();

    JsonNode answer = JsonMapper.builder().build().readTree(searchEmails.call("{\"subject\":\"invoice\"}"));

    assertEquals("Lunch", answer.path("results").path(0).path("subject").asString());
    String notice = answer.path("notice").asString();
    assertTrue(notice.startsWith("No criterion narrowing the search was received, so nothing was searched for"), notice);
    assertTrue(notice.contains("Do not present them as emails matching what the user asked to find"), notice);
    assertTrue(JsonMapper.builder().build().readTree(searchEmails.call("{\"query\":\"lunch\"}")).path("notice").isMissingNode(),
               "a criterion the tool declares is received");
  }

  /**
   * EXO-98432 -- in a mailbox shared with the user, a search with no criterion asks for the
   * newest emails of the user's copy of it and says that nothing was searched for; a folder
   * that is not in that copy is refused, never answered.
   */
  @Test
  void aSharedMailboxSearchWithNoCriterionReadsItsCopyAndSaysSo() throws Exception {
    SharedMailboxEntry share = givenAliceShares();
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, "INBOX")).thenReturn(SHARED_INBOX);
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, "SENT")).thenReturn(null);
    EmailSearchCriteria newest = new EmailSearchCriteria();
    newest.setNewestWithoutCriterion(true);
    when(emailBoxService.searchSharedMailboxMirror(USERNAME, SHARED_INBOX, newest, 5)).thenReturn(newestPage());

    EmailSearchResultsModel answer = emailMcpTool.searchEmails(null, null, null, null, null, 5, OWNER_MAILBOX, null, null, null, null);

    assertEquals(EmailMcpTool.NO_CRITERION_NOTICE, answer.getNotice());
    assertEquals(1, answer.getResults().size());
    assertThrows(IllegalArgumentException.class,
                 () -> emailMcpTool.searchEmails(null, null, null, null, "SENT", 5, OWNER_MAILBOX, null, null, null, null));
    verify(emailBoxService, times(1)).searchSharedMailboxMirror(any(), any(), any(EmailSearchCriteria.class), anyInt());
    verify(emailBoxService, never()).searchEmails(any(), any(EmailSearchCriteria.class), any(), anyInt());
  }

  /**
   * The own-folders guard (EXO-90457): a CUSTOM:<id> key names one of the user's
   * registered folders, which from now on include the INBOX of a mailbox somebody else
   * shared with them; the tool's description promises INBOX, SENT or ARCHIVE, so a
   * registry key is refused before the service is asked, in the words a model can act on.
   */
  @Test
  void searchEmailsRefusesARegistryFolderKey() throws Exception {
    // Were the key let through, the service would answer normally: the refusal below is
    // the guard's, not a downstream failure's.
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq("CUSTOM:42"), anyInt()))
                                                                                                                 .thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                                                       0));

    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                                                   () -> emailMcpTool.searchEmails("invoice", null, null, null, "CUSTOM:42", null, null, null, null, null, null));

    assertTrue(thrown.getMessage().contains("INBOX, SENT or ARCHIVE"), thrown.getMessage());
    verify(emailBoxService, never()).searchEmails(any(), any(EmailSearchCriteria.class), any(), anyInt());
  }

  /**
   * A blank folder must fall back to the INBOX, which the uppercase test above
   * never exercises despite its name.
   */
  @Test
  void searchEmailsDefaultsToTheInboxWhenNoFolderIsGiven() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), eq(MailFolder.INBOX), anyInt()))
                                                                                                                      .thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                                                            0));

    emailMcpTool.searchEmails("invoice", null, null, null, null, null, null, null, null, null, null);
    emailMcpTool.searchEmails("invoice", null, null, null, "  ", null, null, null, null, null, null);

    verify(emailBoxService, times(2)).searchEmails(eq(USERNAME), eq(queryCriteria("invoice")), eq(MailFolder.INBOX), anyInt());
  }

  /**
   * An argument failure the map does not know must not reach the model raw, and
   * must not be swallowed by an NPE: {@code Map.of} rejects a null key, so a
   * message-less exception used to break the catch block itself. The cause is
   * chained either way, so the stack trace survives.
   */
  @Test
  void searchEmailsKeepsAnUnmappedArgumentFailureGeneric() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                       .thenThrow(new NumberFormatException("For input string: \"abc\""));

    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                                                   () -> emailMcpTool.searchEmails("invoice", null, null, null, null, null, null, null, null, null, null));
    assertFalse(thrown.getMessage().contains("For input string"));
    assertNotNull(thrown.getCause());

    // A cause-only exception carries a null message: the old getOrDefault(null, null)
    // threw NPE here instead of reporting anything.
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                       .thenThrow(new IllegalArgumentException(new IllegalStateException("boom")));
    IllegalArgumentException blank = assertThrows(IllegalArgumentException.class,
                                                  () -> emailMcpTool.searchEmails("invoice", null, null, null, null, null, null, null, null, null, null));
    assertNotNull(blank.getMessage());
  }

  /**
   * The mailbox being unreachable is not the mailbox being synchronized: that code
   * comes from fetchSearchedEmail, which this tool never calls. Telling the model to
   * retry shortly would loop it on a call that keeps failing.
   */
  @Test
  void searchEmailsReportsAConnectionFailureRatherThanASyncInProgress() throws Exception {
    when(emailBoxService.searchEmails(eq(USERNAME), any(EmailSearchCriteria.class), any(), anyInt()))
                                                                                                       .thenThrow(new IllegalStateException("Error when searching mailbox of user "
                                                                                                           + USERNAME));

    IllegalStateException thrown = assertThrows(IllegalStateException.class,
                                                () -> emailMcpTool.searchEmails("invoice", null, null, null, null, null, null, null, null, null, null));
    assertFalse(thrown.getMessage().contains("synchroniz"));
    assertTrue(thrown.getMessage().contains("could not be reached"));
    assertNotNull(thrown.getCause());
  }

  // --- list_attachments ----------------------------------------------------

  @Test
  void listAttachmentsReturnsMetadataAndDownloadUrlWithoutBytes() throws Exception {
    Email email = buildEmail(EMAIL_ID);
    EmailAttachment attachment = new EmailAttachment(1L, REMOTE_ID, "1.2", "invoice.pdf", "application/pdf", new byte[] { 1, 2, 3 }, MailFolder.INBOX, null, null, null);
    email.getContent().setAttachments(List.of(attachment));
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(eq(REMOTE_ID), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(false), eq(false), eq(false))).thenReturn(email);

    List<EmailAttachmentModel> attachments = emailMcpTool.listAttachments(REMOTE_ID, null, null);

    assertEquals(1, attachments.size());
    EmailAttachmentModel model = attachments.get(0);
    assertEquals("invoice.pdf", model.getName());
    assertEquals("application/pdf", model.getMimeType());
    assertEquals("1.2", model.getAttachmentId());
    // download_url is the existing authenticated EmailBoxRest endpoint, under the add-on's
    // own REST context: /portal/rest never served it (EXO-90555 review of the tool)
    assertEquals("/email-connector/rest/email-box/attachments/" + REMOTE_ID + "/1.2", model.getDownloadUrl());
    // No attachment bytes ever leave the tool: the model must have no data field
    String json = new ObjectMapper().writeValueAsString(model);
    assertFalse(json.toLowerCase().contains("data"), "Attachment payload must not carry bytes");
  }

  @Test
  void listAttachmentsReturnsEmptyWhenNone() throws Exception {
    Email email = buildEmail(EMAIL_ID);
    email.getContent().setAttachments(null);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(eq(REMOTE_ID), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(false), eq(false), eq(false))).thenReturn(email);

    assertTrue(emailMcpTool.listAttachments(REMOTE_ID, null, null).isEmpty());
  }

  // --- mark_read / mark_unread ---------------------------------------------

  @Test
  void markReadDelegatesToService() throws Exception {
    when(emailBoxService.updateEmailReadStatus(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(true))).thenReturn(0);
    String message = emailMcpTool.markRead(List.of(REMOTE_ID), null, null);
    verify(emailBoxService).updateEmailReadStatus(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(true));
    assertEquals("Marked 1 email(s) as read.", message);
  }

  @Test
  void markUnreadDelegatesToService() throws Exception {
    when(emailBoxService.updateEmailReadStatus(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX), eq(false), eq(true))).thenReturn(0);
    String message = emailMcpTool.markUnread(List.of(REMOTE_ID), null, null);
    verify(emailBoxService).updateEmailReadStatus(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX), eq(false), eq(true));
    assertEquals("Marked 1 email(s) as unread.", message);
  }

  @Test
  void markReadReportsAllFailuresAsFailure() throws Exception {
    when(emailBoxService.updateEmailReadStatus(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(true))).thenReturn(1);
    String message = emailMcpTool.markRead(List.of(REMOTE_ID), null, null);
    // When every email fails, the message must be phrased as a clear failure and
    // must not claim any success.
    assertTrue(message.startsWith("Failed to mark 1 email(s) as read"), message);
    assertFalse(message.contains("Marked 1"), message);
  }

  @Test
  void markReadReportsPartialFailure() throws Exception {
    List<Long> ids = List.of(REMOTE_ID, 888L);
    when(emailBoxService.updateEmailReadStatus(eq(ids), eq(USERNAME), eq(MailFolder.INBOX), eq(true), eq(true))).thenReturn(1);
    String message = emailMcpTool.markRead(ids, null, null);
    assertEquals("Marked 1 of 2 email(s) as read; 1 failed (message not found on server or IMAP write denied).", message);
  }

  // --- send_email ----------------------------------------------------------

  @Test
  void sendEmailBuildsMessageAndSends() throws Exception {
    emailMcpTool.sendEmail(List.of("bob@example.com"),
                           "Hi",
                           "<p>Body</p>",
                           List.of("carol@example.com"),
                           List.of("dan@example.com"), null, null, null);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(captor.capture(), eq(USERNAME));
    Email sent = captor.getValue();
    assertEquals("Hi", sent.getSubject());
    assertEquals("bob@example.com", sent.getTo().get(0).getAddress());
    assertEquals("carol@example.com", sent.getCc().get(0).getAddress());
    assertEquals("dan@example.com", sent.getBcc().get(0).getAddress());
    assertTrue(sent.getContent().isHtml());
  }

  /** EXO-93774 -- the agent asks for a read receipt: the mail carries the request. */
  @Test
  void sendEmailAsksForAReadReceiptWhenTheAgentSaysSo() throws Exception {
    String answer = emailMcpTool.sendEmail(List.of("bob@example.com"), "Hi", "<p>Body</p>", null, null, null, null, Boolean.TRUE);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(captor.capture(), eq(USERNAME));
    assertTrue(captor.getValue().isReadReceiptRequested());
    assertTrue(answer.contains("It asks for a read receipt."), answer);
  }

  /**
   * EXO-93774 -- the agent says nothing: the user's own "request by default" decides, as
   * it does in the composer; an explicit false overrides it.
   */
  @Test
  void sendEmailFollowsTheUsersReadReceiptSettingUnlessTheAgentSays() throws Exception {
    when(readReceiptService.getSettings(USERNAME)).thenReturn(new ReadReceiptSettings(true, null, false));

    emailMcpTool.sendEmail(List.of("bob@example.com"), "Hi", "<p>Body</p>", null, null, null, null, null);
    emailMcpTool.sendEmail(List.of("bob@example.com"), "Hi", "<p>Body</p>", null, null, null, null, Boolean.FALSE);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService, times(2)).sendEmail(captor.capture(), eq(USERNAME));
    assertTrue(captor.getAllValues().get(0).isReadReceiptRequested(), "left out: the user's default");
    assertFalse(captor.getAllValues().get(1).isReadReceiptRequested(), "false: no request");
  }

  /** EXO-93774 -- left out, with the user's default off: no request. */
  @Test
  void sendEmailAsksForNoReadReceiptByDefault() throws Exception {
    String answer = emailMcpTool.sendEmail(List.of("bob@example.com"), "Hi", "<p>Body</p>", null, null, null, null, null);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(captor.capture(), eq(USERNAME));
    assertFalse(captor.getValue().isReadReceiptRequested());
    assertFalse(answer.contains("read receipt"), answer);
  }

  /** EXO-93774 -- in the owner's name, no read receipt is asked, and the answer says why. */
  @Test
  void readReceiptPhraseSaysWhyAMailInTheOwnersNameAsksForNone() {
    assertEquals(" It asks for a read receipt.", EmailMcpTool.readReceiptPhrase(true, null, null));
    assertEquals("", EmailMcpTool.readReceiptPhrase(false, Boolean.FALSE, null));
    assertTrue(EmailMcpTool.readReceiptPhrase(false, Boolean.TRUE, SendMode.AS).contains("in the owner's name never does"));
    assertEquals("", EmailMcpTool.readReceiptPhrase(false, null, SendMode.ON_BEHALF));
  }

  @Test
  void sendEmailFailsWithoutRecipient() {
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.sendEmail(List.of(), "Hi", "<p>Body</p>", null, null, null, null, null));
  }

  // --- reply_email ---------------------------------------------------------

  @Test
  void replyEmailThreadsAndTargetsSender() throws Exception {
    Email original = buildEmail(EMAIL_ID);
    original.setMailHeaderId("<original-message-id@server>");
    original.setSubject("Question");
    original.setSender(new EmailSender("Alice", "alice@example.com", null, null));
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(eq(REMOTE_ID), eq(USERNAME), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(original);

    emailMcpTool.replyEmail(REMOTE_ID, "<p>My answer</p>", null, null, List.of("alice@example.com"), null);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(captor.capture(), eq(USERNAME));
    Email reply = captor.getValue();
    // The reply carries the original Message-ID so the service sets In-Reply-To/References
    assertEquals("<original-message-id@server>", reply.getMailHeaderId());
    assertEquals("Re: Question", reply.getSubject());
    assertEquals("alice@example.com", reply.getTo().get(0).getAddress());
  }

  // --- reply_all -----------------------------------------------------------

  @Test
  void replyAllCcsOthersButNotSelf() throws Exception {
    Email original = buildEmail(EMAIL_ID);
    original.setMailHeaderId("<mid@server>");
    original.setSubject("Re: Team sync");
    original.setSender(new EmailSender("Alice", "alice@example.com", null, null));
    original.setTo(List.of(new EmailRecipient(null, "testuser1@example.com", null, true),
                           new EmailRecipient(null, "dave@example.com", null, false)));
    original.setCc(List.of(new EmailRecipient(null, "erin@example.com", null, false)));
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(eq(REMOTE_ID), eq(USERNAME), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(original);

    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("testuser1@example.com");
    when(userEmailSettingService.getUserEmailSetting(eq(USERNAME))).thenReturn(setting);

    emailMcpTool.replyAll(REMOTE_ID, "<p>Reply all body</p>", null, null, List.of("alice@example.com"), List.of("dave@example.com", "erin@example.com"), null);

    ArgumentCaptor<Email> captor = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(captor.capture(), eq(USERNAME));
    Email reply = captor.getValue();
    assertEquals("alice@example.com", reply.getTo().get(0).getAddress());
    // Subject already starts with Re: so it is not doubled
    assertEquals("Re: Team sync", reply.getSubject());
    List<String> ccAddresses = reply.getCc().stream().map(EmailRecipient::getAddress).toList();
    assertTrue(ccAddresses.contains("dave@example.com"));
    assertTrue(ccAddresses.contains("erin@example.com"));
    // The current user must not be CC'd back on their own reply-all
    assertFalse(ccAddresses.contains("testuser1@example.com"));
  }

  // --- get_email_thread ----------------------------------------------------

  /**
   * The conversation comes back oldest first, attributed, with what each message said
   * and what came with it.
   */
  @Test
  void getEmailThreadReadsTheWholeConversationOldestFirst() throws Exception {
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(threadMessage("<one@server>",
                                                                                                   "Véronika",
                                                                                                   "veronika@example.org",
                                                                                                   "<p>The <b>contract</b></p>"),
                                                                                     threadMessage("<two@server>",
                                                                                                   "Gianni",
                                                                                                   "gianni@example.org",
                                                                                                   "<p>Thursday?</p>")));

    List<EmailThreadMessageModel> thread = emailMcpTool.getEmailThread("thread-1", null);

    assertEquals(2, thread.size());
    assertEquals("Véronika", thread.get(0).getSenderName());
    assertEquals("veronika@example.org", thread.get(0).getSenderAddress());
    assertEquals("The contract", thread.get(0).getBody(), "the body is readable text, not markup");
    assertEquals("Thursday?", thread.get(1).getBody());
  }

  /**
   * A reply the user has not sent is not part of the conversation anyone means to have
   * read back to them — and its text changes every time they type.
   */
  @Test
  void getEmailThreadLeavesOutTheUnsentDraft() throws Exception {
    Email draft = threadMessage("<draft@server>", "Me", "testuser1@example.com", "<p>half a sentence</p>");
    draft.setDraftLocalId("draft-1");
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME)))
                                                                .thenReturn(List.of(threadMessage("<one@server>",
                                                                                                  "Véronika",
                                                                                                  "veronika@example.org",
                                                                                                  "<p>The contract</p>"),
                                                                                    draft));

    List<EmailThreadMessageModel> thread = emailMcpTool.getEmailThread("thread-1", null);

    assertEquals(1, thread.size(), "the draft is not one of the conversation's messages");
    assertEquals("Véronika", thread.get(0).getSenderName());
  }

  /**
   * A long conversation answers its most recent messages, still in reading order. The
   * cap is what keeps a two-hundred-message thread from being answered in full; keeping
   * the RECENT end of it is what keeps the answer useful.
   */
  @Test
  void getEmailThreadAnswersTheMostRecentMessagesInReadingOrder() throws Exception {
    List<Email> longThread = new java.util.ArrayList<>();
    for (int index = 0; index < 40; index++) {
      longThread.add(threadMessage("<m" + index + "@server>", "Véronika", "veronika@example.org", "<p>message " + index + "</p>"));
    }
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(longThread);

    List<EmailThreadMessageModel> thread = emailMcpTool.getEmailThread("thread-1", null);

    assertEquals(25, thread.size());
    assertEquals("message 15", thread.get(0).getBody(), "the kept slice starts where the last twenty-five begin");
    assertEquals("message 39", thread.get(24).getBody(), "and ends at the newest, so the conversation still reads forwards");
  }

  /**
   * A cut body says so. A reader that cannot see where a message stopped will summarise
   * the half it was given with the confidence of the whole.
   */
  @Test
  void getEmailThreadMarksABodyItHadToCut() throws Exception {
    String longBody = "sentence. ".repeat(400);
    when(emailBoxService.getThread(eq("thread-1"),
                                   eq(USERNAME))).thenReturn(List.of(threadMessage("<one@server>",
                                                                                   "Véronika",
                                                                                   "veronika@example.org",
                                                                                   "<p>" + longBody + "</p>")));

    String body = emailMcpTool.getEmailThread("thread-1", null).get(0).getBody();

    assertTrue(body.length() < longBody.length(), "a whole thread of whole bodies is not what this tool answers");
    assertTrue(body.endsWith("[truncated]"), "a message the reader has only partly been given must say so");
  }

  /**
   * Attachments come back as names: what the conversation is about, not a way into it.
   */
  @Test
  void getEmailThreadNamesTheAttachments() throws Exception {
    Email message = threadMessage("<one@server>", "Véronika", "veronika@example.org", "<p>Attached</p>");
    EmailAttachment attachment = new EmailAttachment();
    attachment.setName("contract.pdf");
    message.getContent().setAttachments(List.of(attachment));
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(message));

    assertEquals(List.of("contract.pdf"), emailMcpTool.getEmailThread("thread-1", null).get(0).getAttachmentNames());
  }

  /**
   * A call with no conversation named is refused in words the caller can act on, since
   * the caller is the one that has to correct it.
   */
  @Test
  void getEmailThreadWithoutAThreadIdIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.getEmailThread(" ", null));
  }

  /**
   * Every message of the conversation says which message it is. Without that, the one
   * thing a reader most often wants next — reply to THIS one, read the body that was
   * cut, list what came attached — can only be attempted by searching the mailbox again
   * for a subject and a sender and hoping the newest hit is the same message
   * (EXO-89372).
   */
  @Test
  void getEmailThreadIdentifiesEachMessage() throws Exception {
    Email message = threadMessage("<one@server>", "Véronika", "veronika@example.org", "<p>The contract</p>");
    message.setId(EMAIL_ID);
    message.setMailRemoteId(REMOTE_ID);
    message.setFolder(MailFolder.INBOX);
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(message));

    EmailThreadMessageModel model = emailMcpTool.getEmailThread("thread-1", null).get(0);

    assertEquals(EMAIL_ID, model.getEmailId(), "the handle get_email_by_id takes");
    assertEquals(REMOTE_ID, model.getMailRemoteId(), "the handle reply_email and the other write tools take");
    assertEquals(MailFolder.INBOX, model.getFolder());
    // The ids are only usable if they arrive under the names the tool definition
    // promises: a handle nobody can name is a handle nobody can chain.
    String json = new ObjectMapper().writeValueAsString(model);
    assertTrue(json.contains("\"email_id\":" + EMAIL_ID), json);
    assertTrue(json.contains("\"mail_remote_id\":" + REMOTE_ID), json);
    assertTrue(json.contains("\"folder\":\"INBOX\""), json);
  }

  /**
   * A conversation reliably mixes received and sent mail, and an IMAP UID numbers a
   * message within ONE folder. A sent message that reported no folder — or reported
   * INBOX — would hand out a number that names a different message in the INBOX-scoped
   * write tools, which is precisely the bug EXO-89367 fixed.
   */
  @Test
  void getEmailThreadSaysWhichFolderEachMessageCameFrom() throws Exception {
    Email received = threadMessage("<one@server>", "Véronika", "veronika@example.org", "<p>The contract</p>");
    received.setMailRemoteId(101L);
    received.setFolder(MailFolder.INBOX);
    Email sent = threadMessage("<two@server>", "Me", "testuser1@example.com", "<p>Thursday works</p>");
    sent.setMailRemoteId(101L);
    sent.setFolder(MailFolder.SENT);
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(received, sent));

    List<EmailThreadMessageModel> thread = emailMcpTool.getEmailThread("thread-1", null);

    assertEquals(MailFolder.INBOX, thread.get(0).getFolder());
    assertEquals(MailFolder.SENT, thread.get(1).getFolder(), "a sent message must report SENT, not the reader's default");
    // Same number, two different messages: only the INBOX one hands its UID out
    // (EXO-90555), so the sent one can only be named by its email_id and never reaches
    // the inbox message numbered like it.
    assertEquals(101L, thread.get(0).getMailRemoteId());
    assertNull(thread.get(1).getMailRemoteId(), "a UID outside the own INBOX is never handed out");
  }

  /**
   * A message that does not know where it lives says nothing rather than claiming the
   * inbox. Defaulting a missing folder to INBOX is the same silent assumption EXO-89367
   * was about, and the caller is told not to act on a UID that arrives without one.
   */
  @Test
  void getEmailThreadDoesNotInventAFolderItWasNotGiven() throws Exception {
    Email message = threadMessage("<one@server>", "Véronika", "veronika@example.org", "<p>The contract</p>");
    message.setMailRemoteId(REMOTE_ID);
    message.setFolder(null);
    when(emailBoxService.getThread(eq("thread-1"), eq(USERNAME))).thenReturn(List.of(message));

    EmailThreadMessageModel model = emailMcpTool.getEmailThread("thread-1", null).get(0);

    assertNull(model.getFolder());
    assertFalse(new ObjectMapper().writeValueAsString(model).contains("folder"));
  }

  /**
   * One message of a conversation, as the storage layer hands it over.
   *
   * @param messageId its Message-ID
   * @param senderName the sender's display name
   * @param senderAddress the sender's address
   * @param bodyHtml its stored body
   * @return the message
   */
  private Email threadMessage(String messageId, String senderName, String senderAddress, String bodyHtml) {
    Email email = new Email();
    email.setMailHeaderId(messageId);
    email.setSubject("The contract");
    email.setSender(new EmailSender(senderName, senderAddress, null, null));
    email.setReceivedDate(new Date());
    EmailContent content = new EmailContent();
    content.setBody(bodyHtml);
    email.setContent(content);
    return email;
  }

  // --- archive_email / delete_email ----------------------------------------

  @Test
  void archiveEmailDelegatesToService() throws Exception {
    when(emailBoxService.archiveEmail(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX))).thenReturn(0);
    String result = emailMcpTool.archiveEmail(List.of(REMOTE_ID), null, null);
    verify(emailBoxService).archiveEmail(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX));
    assertTrue(result.contains("Archived 1 of 1"));
  }

  @Test
  void deleteEmailDelegatesToService() throws Exception {
    when(emailBoxService.deleteEmail(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX))).thenReturn(0);
    String result = emailMcpTool.deleteEmail(List.of(REMOTE_ID), null, null);
    verify(emailBoxService).deleteEmail(eq(List.of(REMOTE_ID)), eq(USERNAME), eq(MailFolder.INBOX));
    assertTrue(result.contains("Deleted 1 of 1"));
  }

  // --- shared mailboxes (EXO-90555) -----------------------------------------

  /** The shared mailbox's address, as an agent names it. */
  private static final String OWNER_MAILBOX = "alice@acme.com";

  /** The shared mailbox's registered inbox. */
  private static final String SHARED_INBOX  = "CUSTOM:5";

  /**
   * An accepted Editor share of Alice's mailbox, as the switcher reads it.
   *
   * @return the entry
   */
  private SharedMailboxEntry aliceShare() {
    return new SharedMailboxEntry(100L,
                                  "alice",
                                  "Alice Martin",
                                  OWNER_MAILBOX,
                                  DelegationPreset.EDITOR,
                                  "lrswite",
                                  Map.of(),
                                  SHARED_INBOX,
                                  3,
                                  List.of(),
                                  false,
                                  true);
  }

  /**
   * Alice's mailbox resolves for the caller.
   *
   * @return the entry
   * @throws Exception never
   */
  private SharedMailboxEntry givenAliceShares() throws Exception {
    SharedMailboxEntry share = aliceShare();
    when(emailDelegationService.getSharedMailbox(USERNAME, OWNER_MAILBOX)).thenReturn(share);
    return share;
  }

  /**
   * The shared mailboxes are listed from the mirror alone: no mailbox service call, so
   * no mail server is reached, however many shares there are.
   */
  @Test
  void listSharedMailboxesReadsTheMirrorOnly() {
    SharedMailboxEntry share = aliceShare();
    when(emailDelegationService.getUsableSharedMailboxes(USERNAME)).thenReturn(List.of(share));
    when(emailDelegationService.getMirroredFolders(USERNAME, share)).thenReturn(List.of("INBOX", "SENT"));

    List<SharedMailboxModel> mailboxes = emailMcpTool.listSharedMailboxes();

    assertEquals(1, mailboxes.size());
    SharedMailboxModel alice = mailboxes.get(0);
    assertEquals("Alice Martin", alice.getOwnerName());
    assertEquals(OWNER_MAILBOX, alice.getMailbox());
    assertEquals("alice", alice.getOwnerUsername());
    assertEquals("EDITOR", alice.getAccess());
    assertEquals(3, alice.getUnreadCount());
    assertEquals(List.of("INBOX", "SENT"), alice.getFolders());
    assertTrue(alice.isSentCopy());
    Mockito.verifyNoInteractions(emailBoxService);
  }

  /**
   * A mailbox argument that resolves to nothing is not found, on every tool that takes
   * one -- and never falls back to the user's own mailbox: nothing is read, sent or
   * changed anywhere.
   */
  @Test
  void aMailboxThatIsNotSharedIsNotFoundAndNeverTheUsersOwn() throws Exception {
    when(emailDelegationService.getSharedMailbox(eq(USERNAME), any())).thenThrow(new ObjectNotFoundException("emailConnector.delegation.sharedMailboxNotFound"));
    String nobody = "carol@acme.com";
    List<org.junit.jupiter.api.function.Executable> calls =
                                                          List.of(() -> emailMcpTool.getEmailById(EMAIL_ID, nobody),
                                                                  () -> emailMcpTool.listEmails(null, null, null, null, nobody),
                                                                  () -> emailMcpTool.getUnreadCount(nobody),
                                                                  () -> emailMcpTool.searchEmails("x", null, null, null, null, null, nobody, null, null, null, null),
                                                                  () -> emailMcpTool.getEmailFull(REMOTE_ID, null, nobody),
                                                                  () -> emailMcpTool.listAttachments(REMOTE_ID, null, nobody),
                                                                  () -> emailMcpTool.getEmailThread("thread-1", nobody),
                                                                  () -> emailMcpTool.markRead(List.of(REMOTE_ID), null, nobody),
                                                                  () -> emailMcpTool.markUnread(List.of(REMOTE_ID), null, nobody),
                                                                  () -> emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, nobody, null, null),
                                                                  () -> emailMcpTool.replyEmail(REMOTE_ID, "<p>x</p>", nobody, null, List.of("bob@acme.com"), null),
                                                                  () -> emailMcpTool.replyAll(REMOTE_ID, "<p>x</p>", nobody, null, List.of("bob@acme.com"), List.of(), null),
                                                                  () -> emailMcpTool.forwardEmail(REMOTE_ID, List.of("bob@acme.com"), "<p>x</p>", null, nobody, null, null),
                                                                  () -> emailMcpTool.archiveEmail(List.of(REMOTE_ID), nobody, null),
                                                                  () -> emailMcpTool.deleteEmail(List.of(REMOTE_ID), nobody, null));
    for (org.junit.jupiter.api.function.Executable call : calls) {
      ObjectNotFoundException refused = assertThrows(ObjectNotFoundException.class, call);
      assertTrue(refused.getMessage().contains(nobody), refused.getMessage());
    }
    Mockito.verifyNoInteractions(emailBoxService);
  }

  /** A blank mailbox is the user's own, without asking the delegation service anything. */
  @Test
  void aBlankMailboxIsTheUsersOwn() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(EMAIL_ID, USERNAME)).thenReturn(buildEmail(EMAIL_ID));

    assertNotNull(emailMcpTool.getEmailById(EMAIL_ID, "  "));

    verify(emailBoxService, never()).getSharedMailboxEmailById(anyLong(), any(), anyLong());
    Mockito.verifyNoInteractions(emailDelegationService);
  }

  /**
   * An id read with a mailbox is read in that shared mailbox only: a row the service
   * does not place in that share is not found, and the user's own mailbox is not asked.
   */
  @Test
  void anEmailIdIsReadInTheMailboxNamed() throws Exception {
    givenAliceShares();
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(buildEmail(EMAIL_ID));

    assertEquals(EMAIL_ID, emailMcpTool.getEmailById(EMAIL_ID, OWNER_MAILBOX).getId());
    assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.getEmailById(43L, OWNER_MAILBOX), "not in that share");
    verify(emailBoxService, never()).getOwnMailboxEmailById(anyLong(), any());
  }

  /**
   * A shared mailbox's folder that is not in the mirror is said, never listed or
   * searched as an empty one; one that is, is read by its key, and a hit names the
   * folder, not the key.
   */
  @Test
  void aSharedFolderOutsideTheMirrorIsSaidNotAnsweredEmpty() throws Exception {
    SharedMailboxEntry share = givenAliceShares();
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, "SENT")).thenReturn(null);

    IllegalArgumentException listed = assertThrows(IllegalArgumentException.class,
                                                   () -> emailMcpTool.listEmails(null, null, null, "sent", OWNER_MAILBOX));
    assertTrue(listed.getMessage().contains("not available") && listed.getMessage().contains("Alice Martin"), listed.getMessage());
    IllegalArgumentException searched = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.searchEmails("x", null, null, null, "SENT", null, OWNER_MAILBOX, null, null, null, null));
    assertTrue(searched.getMessage().contains("not an empty folder"), searched.getMessage());
    Mockito.verifyNoInteractions(emailBoxService);

    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, "ARCHIVE")).thenReturn("CUSTOM:7");
    EmailBox archive = new EmailBox();
    archive.setEmails(List.of());
    when(emailBoxService.getEmailBox(USERNAME, "CUSTOM:7")).thenReturn(archive);
    assertTrue(emailMcpTool.listEmails(null, null, null, "ARCHIVE", OWNER_MAILBOX).getEmails().isEmpty());

    EmailSearchResult hit = new EmailSearchResult(9L, "CUSTOM:7", "Budget", null, new Date(), false, false, true, null);
    when(emailBoxService.searchSharedMailboxMirror(USERNAME, "CUSTOM:7", queryCriteria("budget"), 20))
                                                                                                          .thenReturn(new EmailSearchResultPage(List.of(hit), 1));
    EmailSearchResultsModel results = emailMcpTool.searchEmails("budget", null, null, null, "ARCHIVE", null, OWNER_MAILBOX, null, null, null, null);
    assertEquals(1, results.getTotalMatches());
    assertEquals("ARCHIVE", results.getResults().get(0).getFolder(), "the folder's name, never a shared folder's key");
    verify(emailBoxService, never()).searchEmails(any(), any(EmailSearchCriteria.class), any(), anyInt());
  }

  /** The unread count of a shared inbox is the mirror's, reaching no mail server. */
  @Test
  void aSharedUnreadCountReadsTheMirror() throws Exception {
    SharedMailboxEntry share = givenAliceShares();
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, MailFolder.INBOX)).thenReturn(SHARED_INBOX);

    String count = emailMcpTool.getUnreadCount(OWNER_MAILBOX);

    assertTrue(count.startsWith("3 unread") && count.contains("Alice Martin (alice@acme.com)"), count);
    Mockito.verifyNoInteractions(emailBoxService);
  }

  /** A shared inbox not synced yet has no count: said, never "0 unread". */
  @Test
  void aSharedUnreadCountOfAnInboxNotSyncedYetIsSaid() throws Exception {
    SharedMailboxEntry share = givenAliceShares();
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, MailFolder.INBOX)).thenReturn(null);

    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> emailMcpTool.getUnreadCount(OWNER_MAILBOX));
    assertTrue(refused.getMessage().contains("not available"), refused.getMessage());
  }

  /**
   * A conversation read in a shared mailbox names each message's folder -- INBOX, SENT,
   * ARCHIVE -- through the share's roles, never as a shared folder's key, so the
   * "chain only from INBOX" rule applies there too.
   */
  @Test
  void aSharedConversationNamesItsFoldersNeverTheirKeys() throws Exception {
    SharedMailboxEntry share = new SharedMailboxEntry(100L,
                                                      "alice",
                                                      "Alice Martin",
                                                      OWNER_MAILBOX,
                                                      DelegationPreset.EDITOR,
                                                      "lrswite",
                                                      Map.of(),
                                                      SHARED_INBOX,
                                                      3,
                                                      List.of(new SharedMailboxFolder("CUSTOM:6", FolderRole.SENT, "Sent", "lrs", Map.of(), true, "Sent", "/"),
                                                              new SharedMailboxFolder("CUSTOM:7", FolderRole.TRASH, "Trash", "lrs", Map.of(), true, "Trash", "/")),
                                                      false,
                                                      true);
    when(emailDelegationService.getSharedMailbox(USERNAME, OWNER_MAILBOX)).thenReturn(share);
    Email received = threadMessage("<1@x>", "Carol", "carol@acme.com", "<p>Hi</p>");
    received.setFolder(SHARED_INBOX);
    Email answered = threadMessage("<2@x>", "Alice", OWNER_MAILBOX, "<p>Hello</p>");
    answered.setFolder("CUSTOM:6");
    Email trashed = threadMessage("<3@x>", "Carol", "carol@acme.com", "<p>Again</p>");
    trashed.setFolder("CUSTOM:7");
    when(emailBoxService.getThread("thread-1", USERNAME, SHARED_INBOX)).thenReturn(List.of(received, answered, trashed));

    List<EmailThreadMessageModel> thread = emailMcpTool.getEmailThread("thread-1", OWNER_MAILBOX);

    assertEquals(java.util.Arrays.asList("INBOX", "SENT", "TRASH"), thread.stream().map(EmailThreadMessageModel::getFolder).toList());
    assertTrue(thread.stream().allMatch(message -> message.getMailRemoteId() == null), "no UID is handed out for a shared mailbox's mail");
  }

  /** The user's own Sent is listed by name, with no shared mailbox involved. */
  @Test
  void theUsersOwnSentIsListedByName() throws Exception {
    EmailBox sent = new EmailBox();
    sent.setEmails(List.of(buildEmail(1L)));
    when(emailBoxService.getEmailBox(USERNAME, MailFolder.SENT)).thenReturn(sent);

    assertEquals(1, emailMcpTool.listEmails(null, null, null, "sent", null).getEmails().size());
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.listEmails(null, null, null, "TRASH", null));
    Mockito.verifyNoInteractions(emailDelegationService);
  }

  /** sync_now refuses a mailbox rather than syncing the user's own instead. */
  @Test
  void syncNowRefusesAMailbox() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.syncNow(OWNER_MAILBOX));
    Mockito.verifyNoInteractions(emailBoxService);
  }

  /**
   * A reply-all from a shared mailbox reads the original in that mailbox's inbox, sends
   * from the share, leaves both the user and the owner out of the Cc, and says what
   * became of the owner's copy.
   */
  @Test
  void aReplyAllFromASharedMailboxReadsTheOriginalThere() throws Exception {
    givenAliceShares();
    Email original = buildEmail(EMAIL_ID);
    original.setSender(new EmailSender("Carol", "carol@acme.com", null, null));
    original.setTo(List.of(new EmailRecipient(null, OWNER_MAILBOX, null, false), new EmailRecipient(null, "dave@acme.com", null, false)));
    original.setCc(List.of(new EmailRecipient(null, "testuser1@example.com", null, false)));
    original.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(original);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, SHARED_INBOX, false, true, false, false)).thenReturn(original);
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("testuser1@example.com");
    when(userEmailSettingService.getUserEmailSetting(USERNAME)).thenReturn(setting);
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.FILED);

    String result = emailMcpTool.replyAll(null, "<p>Noted</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), List.of("dave@acme.com"), null);

    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(USERNAME), eq(100L));
    assertEquals(List.of("dave@acme.com"), sent.getValue().getCc().stream().map(EmailRecipient::getAddress).toList());
    assertTrue(result.contains("from the mailbox of Alice Martin") && result.contains("A copy was filed"), result);
    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(anyLong(), any(), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
    verify(emailBoxService, never()).sendEmail(any(Email.class), eq(USERNAME));
  }

  /**
   * A forward from a shared mailbox reads the original in that mailbox's inbox too, and
   * an original that is not there is not found -- never looked up in the user's own.
   */
  @Test
  void aForwardFromASharedMailboxReadsTheOriginalThere() throws Exception {
    givenAliceShares();
    Email original = buildEmail(EMAIL_ID);
    original.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(original);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, SHARED_INBOX, false, true, false, false)).thenReturn(original);
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.SKIPPED);

    String result = emailMcpTool.forwardEmail(null, List.of("bob@acme.com"), null, null, OWNER_MAILBOX, EMAIL_ID, null);

    assertTrue(result.contains("No copy was filed"), result);
    assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.forwardEmail(null, List.of("bob@acme.com"), null, null, OWNER_MAILBOX, 888L, null));
    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(anyLong(), any(), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
  }

  /** A send from a shared mailbox whose owner's copy failed says so; the mail went out. */
  @Test
  void aSendFromASharedMailboxSaysTheOwnersCopyFailed() throws Exception {
    givenAliceShares();
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.FAILED);

    String result = emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, OWNER_MAILBOX, null, null);

    assertTrue(result.startsWith("Email sent to bob@acme.com") && result.contains("could not be filed"), result);
  }

  /**
   * A write the share does not allow, or a share withdrawn meanwhile, is refused in
   * words that name the owner.
   */
  @Test
  void aRefusedWriteInASharedMailboxNamesTheOwner() throws Exception {
    givenAliceShares();
    Email inShare = buildEmail(EMAIL_ID);
    inShare.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(inShare);
    when(emailBoxService.updateEmailReadStatus(List.of(REMOTE_ID), USERNAME, SHARED_INBOX, true, true)).thenThrow(new MailboxRightMissingException('s'));
    when(emailBoxService.archiveEmail(List.of(REMOTE_ID), USERNAME, SHARED_INBOX)).thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));
    when(emailBoxService.deleteEmail(List.of(REMOTE_ID), USERNAME, SHARED_INBOX)).thenReturn(0);

    IllegalAccessException marked = assertThrows(IllegalAccessException.class, () -> emailMcpTool.markRead(null, List.of(EMAIL_ID), OWNER_MAILBOX));
    assertTrue(marked.getMessage().contains("does not allow you to change the read state") && marked.getMessage().contains("Alice Martin"),
               marked.getMessage());
    IllegalAccessException archived = assertThrows(IllegalAccessException.class, () -> emailMcpTool.archiveEmail(null, OWNER_MAILBOX, List.of(EMAIL_ID)));
    assertTrue(archived.getMessage().contains("no longer shared with you"), archived.getMessage());
    assertTrue(emailMcpTool.deleteEmail(null, OWNER_MAILBOX, List.of(EMAIL_ID)).contains("in the mailbox of Alice Martin"));
  }

  /**
   * A conversation and an attachment read with a mailbox are read in that shared
   * mailbox: the thread from its inbox, the download address naming its folder.
   */
  @Test
  void aThreadAndAttachmentsAreReadInTheMailboxNamed() throws Exception {
    givenAliceShares();
    when(emailBoxService.getThread("thread-1", USERNAME, SHARED_INBOX)).thenReturn(List.of());
    Email withAttachment = buildEmail(EMAIL_ID);
    EmailAttachment attachment = new EmailAttachment();
    attachment.setName("invoice.pdf");
    attachment.setAttachmentRemoteId("1.2");
    withAttachment.getContent().setAttachments(List.of(attachment));
    withAttachment.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(withAttachment);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, SHARED_INBOX, true, false, false, false)).thenReturn(withAttachment);

    assertTrue(emailMcpTool.getEmailThread("thread-1", OWNER_MAILBOX).isEmpty());
    verify(emailBoxService, never()).getThread("thread-1", USERNAME);
    assertEquals("/email-connector/rest/email-box/attachments/" + REMOTE_ID + "/1.2?folder=CUSTOM%3A5",
                 emailMcpTool.listAttachments(null, EMAIL_ID, OWNER_MAILBOX).get(0).getDownloadUrl());
  }

  // --- one mail, never another folder's mail with the same number (EXO-90555) ------

  /** The local id of a mail of Sent, whose UID is also the UID of an INBOX mail. */
  private static final long SENT_EMAIL_ID = 50L;

  /**
   * A mail of a folder other than the inbox, numbered like the inbox mail REMOTE_ID.
   *
   * @param folder the folder key it is cached under
   * @return the row
   */
  private Email sentMail(String folder) {
    Email sent = buildEmail(SENT_EMAIL_ID);
    sent.setFolder(folder);
    sent.setSubject("Our offer");
    sent.setSender(new EmailSender("Me", "testuser1@example.com", null, null));
    sent.setTo(List.of(new EmailRecipient(null, "client@acme.com", null, false)));
    return sent;
  }

  /**
   * A Sent mail named by its email_id is replied to and forwarded as itself -- read in
   * Sent -- and the INBOX mail with the same UID is never read, let alone answered.
   */
  @Test
  void aSentMailIsAnsweredAsItselfNeverAsTheInboxMailNumberedLikeIt() throws Exception {
    Email sent = sentMail(MailFolder.SENT);
    when(emailBoxService.getOwnMailboxEmailById(SENT_EMAIL_ID, USERNAME)).thenReturn(sent);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, MailFolder.SENT, false, true, false, false)).thenReturn(sent);

    String replied = emailMcpTool.replyEmail(null, "<p>Any news?</p>", null, SENT_EMAIL_ID, List.of("testuser1@example.com"), null);
    String forwarded = emailMcpTool.forwardEmail(null, List.of("boss@acme.com"), null, null, null, SENT_EMAIL_ID, null);

    ArgumentCaptor<Email> out = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService, times(2)).sendEmail(out.capture(), eq(USERNAME));
    assertEquals("Re: Our offer", out.getAllValues().get(0).getSubject(), replied);
    assertEquals("Fwd: Our offer", out.getAllValues().get(1).getSubject(), forwarded);
    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(anyLong(), any(), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
  }

  /**
   * The same in a shared mailbox: its Sent mail is read in its Sent, never in its inbox
   * nor in the user's own.
   */
  @Test
  void aSharedSentMailIsAnsweredAsItself() throws Exception {
    givenAliceShares();
    Email sent = sentMail("CUSTOM:6");
    when(emailBoxService.getSharedMailboxEmailById(SENT_EMAIL_ID, USERNAME, 100L)).thenReturn(sent);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, "CUSTOM:6", false, true, false, false)).thenReturn(sent);
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.FILED);

    emailMcpTool.replyEmail(null, "<p>Any news?</p>", OWNER_MAILBOX, SENT_EMAIL_ID, List.of("testuser1@example.com"), null);

    verify(emailBoxService).sendEmail(any(Email.class), eq(USERNAME), eq(100L));
    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(anyLong(), any(), eq(SHARED_INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(anyLong(), any(), eq(MailFolder.INBOX), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
  }

  /**
   * An inbox tool given a Sent mail refuses and does nothing -- own or shared -- rather
   * than archiving, deleting or marking the inbox mail numbered like it.
   */
  @Test
  void anInboxToolGivenASentMailRefusesAndDoesNothing() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(SENT_EMAIL_ID, USERNAME)).thenReturn(sentMail(MailFolder.SENT));
    SharedMailboxEntry share = givenAliceShares();
    when(emailBoxService.getSharedMailboxEmailById(SENT_EMAIL_ID, USERNAME, share.delegationId())).thenReturn(sentMail("CUSTOM:6"));

    IllegalArgumentException archived = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.archiveEmail(null, null, List.of(SENT_EMAIL_ID)));
    assertTrue(archived.getMessage().contains("SENT folder") && archived.getMessage().contains("nothing was done"), archived.getMessage());
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.deleteEmail(null, null, List.of(SENT_EMAIL_ID)));
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.markRead(null, List.of(SENT_EMAIL_ID), null));
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.addEmailCategory(null, 3L, List.of(SENT_EMAIL_ID)));
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.archiveEmail(null, OWNER_MAILBOX, List.of(SENT_EMAIL_ID)));
    verify(emailBoxService, never()).archiveEmail(any(), any(), any());
    verify(emailBoxService, never()).deleteEmail(any(), any(), any());
    verify(emailBoxService, never()).updateEmailReadStatus(any(), any(), any(), anyBoolean(), anyBoolean());
    verify(emailBoxService, never()).linkEmailsToCategory(any(), anyLong(), any());
  }

  /**
   * A mail_remote_id that is not the email_id's, a UID alone in a shared mailbox, and a
   * row that is no longer where it was read are all refused, and nothing is sent.
   */
  @Test
  void aMismatchIsRefusedAndNothingIsSent() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(SENT_EMAIL_ID, USERNAME)).thenReturn(sentMail(MailFolder.SENT));
    Email inbox = buildEmail(EMAIL_ID);
    when(emailBoxService.getOwnMailboxEmailById(EMAIL_ID, USERNAME)).thenReturn(inbox);

    IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.replyEmail(888L, "<p>x</p>", null, SENT_EMAIL_ID, List.of("testuser1@example.com"), null));
    assertTrue(mismatch.getMessage().contains("not the same mail"), mismatch.getMessage());
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.archiveEmail(List.of(888L), null, List.of(EMAIL_ID)));
    IllegalArgumentException withANull = assertThrows(IllegalArgumentException.class,
                                                       () -> emailMcpTool.archiveEmail(java.util.Arrays.asList((Long) null), null, List.of(EMAIL_ID)));
    assertTrue(withANull.getMessage().contains("do not name the same mails"), withANull.getMessage());
    IllegalArgumentException nullEmailId = assertThrows(IllegalArgumentException.class,
                                                        () -> emailMcpTool.archiveEmail(null, null, java.util.Arrays.asList((Long) null)));
    assertTrue(nullEmailId.getMessage().contains("email_ids must not contain a null"), nullEmailId.getMessage());
    assertThrows(IllegalArgumentException.class,
                 () -> emailMcpTool.archiveEmail(null, null, java.util.Arrays.asList(EMAIL_ID, null)),
                 "a null beside a valid id is refused too");
    givenAliceShares();
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.replyAll(REMOTE_ID, "<p>x</p>", OWNER_MAILBOX, null, List.of("x@acme.com"), List.of(), null));
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.deleteEmail(List.of(REMOTE_ID), OWNER_MAILBOX, null));
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.replyEmail(null, "<p>x</p>", null, null, List.of("x@acme.com"), null), "a mail must be named");
    // The row found at that folder and number is another mail than the one named.
    Email another = sentMail(MailFolder.SENT);
    another.setId(99L);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, MailFolder.SENT, false, true, false, false)).thenReturn(another);
    assertThrows(IllegalStateException.class, () -> emailMcpTool.forwardEmail(null, List.of("x@acme.com"), null, null, null, SENT_EMAIL_ID, null));

    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any());
    verify(emailBoxService, never()).archiveEmail(any(), any(), any());
    verify(emailBoxService, never()).deleteEmail(any(), any(), any());
  }

  /**
   * An email names its folder, and hands out its UID only when it is a mail of the
   * user's own INBOX: a Sent mail's model carries its email_id and folder, no UID; a
   * mail of an own folder without a role names no folder.
   */
  @Test
  void theModelCarriesTheFolderAndAUidOnlyForTheOwnInbox() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(SENT_EMAIL_ID, USERNAME)).thenReturn(sentMail(MailFolder.SENT));
    when(emailBoxService.getOwnMailboxEmailById(EMAIL_ID, USERNAME)).thenReturn(buildEmail(EMAIL_ID));
    Email custom = buildEmail(51L);
    custom.setFolder("CUSTOM:12");
    when(emailBoxService.getOwnMailboxEmailById(51L, USERNAME)).thenReturn(custom);

    EmailModel sent = emailMcpTool.getEmailById(SENT_EMAIL_ID, null);
    assertEquals("SENT", sent.getFolder());
    assertNull(sent.getMailRemoteId());
    assertEquals(SENT_EMAIL_ID, sent.getId());
    String json = new ObjectMapper().writeValueAsString(sent);
    assertTrue(json.contains("\"folder\":\"SENT\"") && json.contains("\"email_id\":" + SENT_EMAIL_ID), json);
    EmailModel inbox = emailMcpTool.getEmailById(EMAIL_ID, null);
    assertEquals("INBOX", inbox.getFolder());
    assertEquals(REMOTE_ID, inbox.getMailRemoteId());
    assertNull(emailMcpTool.getEmailById(51L, null).getFolder(), "never an internal folder key");

    SharedMailboxEntry share = givenAliceShares();
    Email sharedInbox = buildEmail(EMAIL_ID);
    sharedInbox.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, share.delegationId())).thenReturn(sharedInbox);
    EmailModel shared = emailMcpTool.getEmailById(EMAIL_ID, OWNER_MAILBOX);
    assertEquals("INBOX", shared.getFolder());
    assertNull(shared.getMailRemoteId(), "a shared mailbox's mail is named by email_id");
  }

  /** A search hit hands out a UID only for the user's own INBOX, and a shared hit its email_id. */
  @Test
  void aSearchHitHandsOutAUidOnlyForTheOwnInbox() throws Exception {
    EmailSearchResult sentHit = new EmailSearchResult(REMOTE_ID, MailFolder.SENT, "Our offer", null, new Date(), true, false, true, null);
    when(emailBoxService.searchEmails(USERNAME, queryCriteria("offer"), MailFolder.SENT, 20)).thenReturn(new EmailSearchResultPage(List.of(sentHit), 1));
    assertNull(emailMcpTool.searchEmails("offer", null, null, null, "SENT", null, null, null, null, null, null).getResults().get(0).getMailRemoteId());

    SharedMailboxEntry share = givenAliceShares();
    when(emailDelegationService.getMirroredFolderKey(USERNAME, share, "INBOX")).thenReturn(SHARED_INBOX);
    EmailSearchResult sharedHit = new EmailSearchResult(REMOTE_ID, SHARED_INBOX, "Budget", null, new Date(), false, false, true, null, EMAIL_ID);
    when(emailBoxService.searchSharedMailboxMirror(USERNAME, SHARED_INBOX, queryCriteria("budget"), 20)).thenReturn(new EmailSearchResultPage(List.of(sharedHit), 1));
    EmailSearchHitModel hit = emailMcpTool.searchEmails("budget", null, null, null, null, null, OWNER_MAILBOX, null, null, null, null).getResults().get(0);
    assertNull(hit.getMailRemoteId());
    assertEquals(EMAIL_ID, hit.getEmailId());
  }

  // --- every hit names its mail by email_id; a UID is not an email_id (EXO-90555) --

  /**
   * An own-INBOX search hit already synced carries the email_id of its own row, and a
   * hit not synced yet carries none -- the UID alone, for an own-INBOX hit.
   */
  @Test
  void anOwnInboxSearchHitCarriesTheEmailIdOfItsRow() throws Exception {
    EmailSearchResult synced = new EmailSearchResult(8L, MailFolder.INBOX, "From Alice", null, new Date(), false, false, true, null, 42L);
    EmailSearchResult notYet = new EmailSearchResult(9L, MailFolder.INBOX, "From Carol", null, new Date(), false, false, false, null);
    when(emailBoxService.searchEmails(USERNAME, queryCriteria("alice"), MailFolder.INBOX, 20)).thenReturn(new EmailSearchResultPage(List.of(synced, notYet), 2));

    List<EmailSearchHitModel> hits = emailMcpTool.searchEmails("alice", null, null, null, null, null, null, null, null, null, null).getResults();

    assertEquals(42L, hits.get(0).getEmailId());
    assertEquals(8L, hits.get(0).getMailRemoteId());
    assertNull(hits.get(1).getEmailId(), "not synced yet");
    assertEquals(9L, hits.get(1).getMailRemoteId());
  }

  /**
   * A UID passed as an email_id is looked up as a row id and nothing else: with no such
   * row it is refused in words that name the id and say what an email_id is, and no
   * lookup by UID is ever tried in its place; given as both, it must be one row's.
   */
  @Test
  void aUidPassedAsAnEmailIdNeverResolvesToAnotherMail() throws Exception {
    when(emailBoxService.getOwnMailboxEmailById(8L, USERNAME)).thenReturn(null);

    ObjectNotFoundException byId = assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.getEmailById(8L, null));
    assertEquals("No email with email_id 8 in your mailbox. email_id is the local id every reading tool returns as email_id, "
        + "not the mail_remote_id numbering a mail within its folder.", byId.getMessage());
    ObjectNotFoundException toReply = assertThrows(ObjectNotFoundException.class, () -> emailMcpTool.replyEmail(null, "<p>x</p>", null, 8L, List.of("alice@example.com"), null));
    assertTrue(toReply.getMessage().startsWith("No email with email_id 8 in your mailbox."), toReply.getMessage());
    // Row 8 exists, and is another mail than the one numbered 8 in the inbox.
    Email rowEight = buildEmail(8L);
    rowEight.setMailRemoteId(3L);
    when(emailBoxService.getOwnMailboxEmailById(8L, USERNAME)).thenReturn(rowEight);
    assertThrows(IllegalArgumentException.class, () -> emailMcpTool.replyEmail(8L, "<p>x</p>", null, 8L, List.of("alice@example.com"), null), "the same number as both ids");

    verify(emailBoxService, never()).getEmailByMailRemoteIdAndUserId(eq(8L), any(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
  }

  // --- the reply approval names its recipients, and the server holds the agent to them (EXO-90592)

  /**
   * An original of the user's own inbox: from Alice, to the user and Dave, copying Erin.
   *
   * @return the original, as both the id and the UID read it
   */
  private Email givenAnOwnOriginal() throws Exception {
    Email original = buildEmail(EMAIL_ID);
    original.setMailHeaderId("<mid@server>");
    original.setSender(new EmailSender("Alice", "alice@example.com", null, null));
    original.setTo(List.of(new EmailRecipient(null, "testuser1@example.com", null, true),
                           new EmailRecipient("Dave", "dave@example.com", null, false)));
    original.setCc(List.of(new EmailRecipient("Erin", "erin@example.com", null, false)));
    when(emailBoxService.getOwnMailboxEmailById(EMAIL_ID, USERNAME)).thenReturn(original);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, MailFolder.INBOX, false, true, false, false)).thenReturn(original);
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("testuser1@example.com");
    when(userEmailSettingService.getUserEmailSetting(USERNAME)).thenReturn(setting);
    return original;
  }

  /**
   * An original of Alice's shared inbox: from Carol, to Alice and Dave, copying the user.
   *
   * @return the original, as both the id and the UID read it
   */
  private Email givenASharedOriginal() throws Exception {
    givenAliceShares();
    Email original = buildEmail(EMAIL_ID);
    original.setFolder(SHARED_INBOX);
    original.setSender(new EmailSender("Carol", "carol@acme.com", null, null));
    original.setTo(List.of(new EmailRecipient(null, OWNER_MAILBOX, null, false), new EmailRecipient(null, "dave@acme.com", null, false)));
    original.setCc(List.of(new EmailRecipient(null, "testuser1@example.com", null, false)));
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(original);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, SHARED_INBOX, false, true, false, false)).thenReturn(original);
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("testuser1@example.com");
    when(userEmailSettingService.getUserEmailSetting(USERNAME)).thenReturn(setting);
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.FILED);
    return original;
  }

  /**
   * The criteria the tool builds for a search by free text alone, as the service receives
   * them: compared by value, so a stray criterion fails the stub.
   *
   * @param query the free text
   * @return the criteria
   */
  private static EmailSearchCriteria queryCriteria(String query) {
    EmailSearchCriteria criteria = new EmailSearchCriteria();
    criteria.setQuery(query);
    return criteria;
  }

  /** One email of a folder that holds 500, as the service answers a search. */
  private static EmailSearchResultPage newestPage() {
    return new EmailSearchResultPage(List.of(new EmailSearchResult(42L,
                                                                   MailFolder.INBOX,
                                                                   "Lunch",
                                                                   new EmailSender("Alice", "alice@example.com", null, null),
                                                                   new Date(),
                                                                   false,
                                                                   false,
                                                                   false,
                                                                   null)),
                                     500);
  }

  /**
   * Asserts a call is refused as a recipient mismatch.
   *
   * @param call the reply
   * @param why what the recipients got wrong, for the failure message
   */
  private static void assertRefusedAsAMismatch(org.junit.jupiter.api.function.Executable call, String why) {
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, call, why);
    assertTrue(refused.getMessage().startsWith("Nothing was sent"), why + ": " + refused.getMessage());
  }

  /** Asserts nothing at all was sent, from the user's own mailbox or a shared one. */
  private void assertNothingSent() throws Exception {
    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any());
  }

  /**
   * A reply whose to is not the original's sender -- another address, an extra one,
   * none at all -- is refused and nothing is sent, from the user's own mailbox and
   * from a shared one.
   */
  @Test
  void aReplyToAnyoneButTheSenderIsRefusedAndNothingIsSent() throws Exception {
    givenAnOwnOriginal();
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("mallory@evil.com"), null), "different");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("alice@example.com", "mallory@evil.com"), null),
                             "extra");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(REMOTE_ID, "<p>x</p>", null, null, List.of(), null), "missing");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(REMOTE_ID, "<p>x</p>", null, null, null, null), "none given");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("testuser1@example.com"), null),
                             "the user, who is not the sender");
    givenASharedOriginal();
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("mallory@evil.com"), null),
                             "shared, different");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com", "dave@acme.com"), null),
                             "shared, extra");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of(), null), "shared, missing");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of(OWNER_MAILBOX), null),
                             "shared, the owner, who is not the sender");
    assertNothingSent();
  }

  /**
   * A reply-all whose to or cc is not what the original gives -- another address, an
   * extra one, a missing one, one moved between to and cc -- is refused and nothing is
   * sent, from the user's own mailbox and from a shared one.
   */
  @Test
  void aReplyAllToAnyoneButTheOriginalsRecipientsIsRefusedAndNothingIsSent() throws Exception {
    givenAnOwnOriginal();
    List<String> sender = List.of("alice@example.com");
    List<String> copied = List.of("dave@example.com", "erin@example.com");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, List.of("mallory@evil.com"), copied, null), "to different");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, List.of("alice@example.com", "mallory@evil.com"), copied, null),
                             "to extra");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, null, copied, null), "to missing");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, sender, List.of("dave@example.com", "mallory@evil.com"), null),
                             "cc different");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null,
                                                         "<p>x</p>",
                                                         null,
                                                         EMAIL_ID,
                                                         sender,
                                                         List.of("dave@example.com", "erin@example.com", "mallory@evil.com"), null),
                             "cc extra");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, sender, List.of("dave@example.com"), null), "cc missing");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, sender, null, null), "cc none given");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null,
                                                         "<p>x</p>",
                                                         null,
                                                         EMAIL_ID,
                                                         List.of("alice@example.com", "dave@example.com"),
                                                         List.of("erin@example.com"), null),
                             "moved from cc to to");
    givenASharedOriginal();
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("mallory@evil.com"), List.of("dave@acme.com"), null),
                             "shared, to different");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null,
                                                         "<p>x</p>",
                                                         OWNER_MAILBOX,
                                                         EMAIL_ID,
                                                         List.of("carol@acme.com"),
                                                         List.of("dave@acme.com", "mallory@evil.com"), null),
                             "shared, cc extra");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), List.of(), null),
                             "shared, cc missing");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), List.of("erin@acme.com"), null),
                             "shared, cc different");
    assertNothingSent();
  }

  /**
   * Only ASCII letters compare case-blind: an original sender whose domain holds
   * the Kelvin sign, which a full lower-casing turns into {@code k}, is not the
   * ASCII address it looks like. The reply naming that ASCII address is refused,
   * the one naming the address as written goes to it.
   */
  @Test
  void aNonAsciiLetterIsNotItsAsciiLookAlike() throws Exception {
    Email original = givenAnOwnOriginal();
    original.setSender(new EmailSender("Alice", "alice@\u212Aey.com", null, null));

    assertRefusedAsAMismatch(() -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("alice@key.com"), null), "ASCII look-alike");
    assertNothingSent();

    emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("ALICE@\u212Aey.com"), null);
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(USERNAME));
    assertEquals("alice@\u212Aey.com", sent.getValue().getTo().get(0).getAddress());
  }

  /**
   * A reply-all leaves out of its Cc the user's own address, and only that one: an
   * original recipient whose domain holds the Kelvin sign is another address than
   * the user's ASCII one, so it stays copied, and naming it is accepted.
   */
  @Test
  void aReplyAllKeepsTheUsersNonAsciiLookAlikeInCc() throws Exception {
    Email original = givenAnOwnOriginal();
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("me@key.com");
    when(userEmailSettingService.getUserEmailSetting(USERNAME)).thenReturn(setting);
    original.setTo(List.of(new EmailRecipient(null, "me@key.com", null, true), new EmailRecipient(null, "me@\u212Aey.com", null, false)));
    original.setCc(List.of());

    emailMcpTool.replyAll(null, "<p>x</p>", null, EMAIL_ID, List.of("alice@example.com"), List.of("me@\u212Aey.com"), null);

    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(USERNAME));
    assertEquals(List.of("me@\u212Aey.com"), sent.getValue().getCc().stream().map(EmailRecipient::getAddress).toList());
  }

  /**
   * A reply-all from a shared mailbox leaves the owner out of its Cc, and only the
   * owner: an original recipient spelt with a dotted capital I, which a case-blind
   * comparison folds to the owner's {@code i}, is another address, so it stays
   * copied, and naming it is accepted.
   */
  @Test
  void aSharedReplyAllKeepsTheOwnersNonAsciiLookAlikeInCc() throws Exception {
    Email original = givenASharedOriginal();
    original.setTo(List.of(new EmailRecipient(null, OWNER_MAILBOX, null, false), new EmailRecipient(null, "al\u0130ce@acme.com", null, false)));
    original.setCc(List.of());

    emailMcpTool.replyAll(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), List.of("al\u0130ce@acme.com"), null);

    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(USERNAME), eq(100L));
    assertEquals(List.of("al\u0130ce@acme.com"), sent.getValue().getCc().stream().map(EmailRecipient::getAddress).toList());
  }

  /**
   * The same recipients spelt otherwise -- another case, surrounding blanks, another
   * order, twice -- are accepted, and what is sent is the list worked out from
   * the original, never the spelling given.
   */
  @Test
  void theSameRecipientsSpeltOtherwiseAreAcceptedAndTheServersListIsSent() throws Exception {
    givenAnOwnOriginal();

    emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("  ALICE@Example.COM "), null);
    emailMcpTool.replyAll(null,
                          "<p>x</p>",
                          null,
                          EMAIL_ID,
                          List.of("Alice@example.com", "alice@EXAMPLE.com"),
                          List.of(" Erin@Example.com", "Dave@EXAMPLE.com\t", "erin@example.com"), null);

    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService, times(2)).sendEmail(sent.capture(), eq(USERNAME));
    Email reply = sent.getAllValues().get(0);
    assertEquals(1, reply.getTo().size());
    assertEquals("alice@example.com", reply.getTo().get(0).getAddress());
    assertEquals("Alice", reply.getTo().get(0).getName(), "the original's recipient is sent, not the spelling given");
    Email replyAll = sent.getAllValues().get(1);
    assertEquals(List.of("alice@example.com"), replyAll.getTo().stream().map(EmailRecipient::getAddress).toList());
    assertEquals(List.of("dave@example.com", "erin@example.com"), replyAll.getCc().stream().map(EmailRecipient::getAddress).toList());
    assertEquals(List.of("Dave", "Erin"), replyAll.getCc().stream().map(EmailRecipient::getName).toList());
  }

  /**
   * An entry that is not a bare address is refused, even when the address it wraps is
   * the right one: the approval card shows the entry as given, as sanitised HTML, and
   * would show the name while the bracketed address vanishes as a tag. A blank entry,
   * or an empty pair of brackets, is refused rather than dropped: the card would list
   * someone who gets nothing.
   */
  @Test
  void aRecipientThatIsNotABareAddressIsRefusedAndNothingIsSent() throws Exception {
    givenAnOwnOriginal();
    for (List<String> to : List.of(List.of("Someone Else <alice@example.com>"),
                                   List.of("boss@corp.com <alice@example.com>"),
                                   List.of("<alice@example.com>"),
                                   List.of("\"Alice\" alice@example.com"),
                                   List.of("alice@example.com", "boss@corp.com <>"),
                                   List.of("alice@example.com", " "),
                                   List.of("alice@example.com, boss@corp.com"),
                                   List.of("alice@example.com;boss@corp.com"),
                                   List.of("boss@corp.com alice@example.com"),
                                   List.of("alice&commat@example.com"))) {
      IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                      () -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, to, null),
                                                      to.toString());
      assertTrue(refused.getMessage().contains("must list bare addresses"), to + ": " + refused.getMessage());
    }
    IllegalArgumentException inCc = assertThrows(IllegalArgumentException.class,
                                                 () -> emailMcpTool.replyAll(null,
                                                                             "<p>x</p>",
                                                                             null,
                                                                             EMAIL_ID,
                                                                             List.of("alice@example.com"),
                                                                             List.of("dave@example.com", "Erin <erin@example.com>"), null));
    assertTrue(inCc.getMessage().contains("cc must list bare addresses"), inCc.getMessage());
    assertNothingSent();
  }

  /**
   * An original whose recipients include one that is not a bare address -- a group --
   * cannot be replied to all: no given cc could match it, and the refusal says why
   * instead of asking for an address the agent cannot give. Nothing is sent.
   */
  @Test
  void anOriginalWithARecipientNoCardCanShowIsRefusedInWords() throws Exception {
    Email original = givenAnOwnOriginal();
    original.setCc(List.of(new EmailRecipient(null, "undisclosed-recipients:;", null, false)));

    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                    () -> emailMcpTool.replyAll(null,
                                                                                "<p>x</p>",
                                                                                null,
                                                                                EMAIL_ID,
                                                                                List.of("alice@example.com"),
                                                                                List.of("dave@example.com"), null));
    assertTrue(refused.getMessage().contains("\"undisclosed-recipients:;\", which is not an address"), refused.getMessage());
    original.setSender(new EmailSender(null, "\"odd name\"@example.com", null, null));
    IllegalArgumentException toSender = assertThrows(IllegalArgumentException.class,
                                                     () -> emailMcpTool.replyEmail(null, "<p>x</p>", null, EMAIL_ID, List.of("odd@example.com"), null));
    assertTrue(toSender.getMessage().contains("which is not an address") && !toSender.getMessage().contains("use reply_email"),
               "never sent back to the tool that refused: " + toSender.getMessage());
    assertTrue(refused.getMessage().contains("use reply_email"), "a reply to the sender alone is still open: " + refused.getMessage());
    assertNothingSent();
  }

  /**
   * A reply-all's cc may list the user's own address and, from a shared mailbox, its
   * owner's -- the agent copying the original's To does -- and they are still left out
   * of what is sent. Everywhere else they are recipients like any other: the owner in
   * to, when not the sender, is refused.
   */
  @Test
  void aReplyAllToleratesTheSendingSideInCcAndStillLeavesItOut() throws Exception {
    givenAnOwnOriginal();
    emailMcpTool.replyAll(null,
                          "<p>x</p>",
                          null,
                          EMAIL_ID,
                          List.of("alice@example.com"),
                          List.of("TestUser1@example.com", "dave@example.com", "erin@example.com"), null);
    ArgumentCaptor<Email> own = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(own.capture(), eq(USERNAME));
    assertEquals(List.of("dave@example.com", "erin@example.com"), own.getValue().getCc().stream().map(EmailRecipient::getAddress).toList());

    givenASharedOriginal();
    emailMcpTool.replyAll(null,
                          "<p>x</p>",
                          OWNER_MAILBOX,
                          EMAIL_ID,
                          List.of("carol@acme.com"),
                          List.of(OWNER_MAILBOX, "dave@acme.com", "testuser1@example.com"), null);
    ArgumentCaptor<Email> shared = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(shared.capture(), eq(USERNAME), eq(100L));
    assertEquals(List.of("dave@acme.com"), shared.getValue().getCc().stream().map(EmailRecipient::getAddress).toList());

    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null,
                                                         "<p>x</p>",
                                                         OWNER_MAILBOX,
                                                         EMAIL_ID,
                                                         List.of("carol@acme.com", OWNER_MAILBOX),
                                                         List.of("dave@acme.com"), null),
                             "the owner in to");
    assertRefusedAsAMismatch(() -> emailMcpTool.replyAll(null,
                                                         "<p>x</p>",
                                                         null,
                                                         EMAIL_ID,
                                                         List.of("alice@example.com"),
                                                         List.of(OWNER_MAILBOX, "dave@example.com", "erin@example.com"), null),
                             "in the user's own mailbox, the owner of another is nobody to leave out");
    verify(emailBoxService, times(1)).sendEmail(any(Email.class), eq(USERNAME));
    verify(emailBoxService, times(1)).sendEmail(any(Email.class), eq(USERNAME), eq(100L));
  }

  /**
   * Each message of a conversation carries the addresses it was sent and copied to:
   * a reply-all onto it names them on the approval.
   */
  @Test
  void aConversationMessageCarriesItsToAndCc() throws Exception {
    Email message = threadMessage("<one@server>", "Alice", "alice@example.com", "<p>Hi</p>");
    message.setTo(List.of(new EmailRecipient("Dave", "dave@example.com", null, false)));
    message.setCc(List.of(new EmailRecipient(null, "erin@example.com", null, false), new EmailRecipient(null, " ", null, false)));
    when(emailBoxService.getThread("thread-1", USERNAME)).thenReturn(List.of(message));

    EmailThreadMessageModel read = emailMcpTool.getEmailThread("thread-1", null).get(0);

    assertEquals(List.of("dave@example.com"), read.getTo());
    assertEquals(List.of("erin@example.com"), read.getCc());
    String json = new ObjectMapper().writeValueAsString(read);
    assertTrue(json.contains("\"to\":[\"dave@example.com\"]") && json.contains("\"cc\":[\"erin@example.com\"]"), json);
  }

  // --- in whose name the agent writes (EXO-90585) ---------------------------

  /**
   * Alice's mailbox resolves for the caller, and her share lets the caller write in her
   * name in the shapes given, as the mirror computed them.
   *
   * @param sendModes the usable shapes
   * @return the entry
   * @throws Exception never
   */
  private SharedMailboxEntry givenAliceSharesWithSendModes(SendMode... sendModes) throws Exception {
    SharedMailboxEntry plain = aliceShare();
    SharedMailboxEntry share = new SharedMailboxEntry(plain.delegationId(),
                                                      plain.ownerId(),
                                                      plain.ownerFullName(),
                                                      plain.ownerMailbox(),
                                                      plain.preset(),
                                                      plain.rights(),
                                                      plain.affordances(),
                                                      plain.folderKey(),
                                                      plain.unreadCount(),
                                                      plain.folders(),
                                                      plain.inboxOnly(),
                                                      plain.sentCopy(),
                                                      List.of(sendModes));
    when(emailDelegationService.getSharedMailbox(USERNAME, OWNER_MAILBOX)).thenReturn(share);
    return share;
  }

  /**
   * Alice's inbox holds the mail {@code EMAIL_ID}, from Carol, to Alice and Dave, copied
   * to the caller.
   *
   * @throws Exception never
   */
  private void givenAMailInAlicesInbox() throws Exception {
    Email original = buildEmail(EMAIL_ID);
    original.setSender(new EmailSender("Carol", "carol@acme.com", null, null));
    original.setTo(List.of(new EmailRecipient(null, OWNER_MAILBOX, null, false), new EmailRecipient(null, "dave@acme.com", null, false)));
    original.setCc(List.of(new EmailRecipient(null, "testuser1@example.com", null, false)));
    original.setFolder(SHARED_INBOX);
    when(emailBoxService.getSharedMailboxEmailById(EMAIL_ID, USERNAME, 100L)).thenReturn(original);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(REMOTE_ID, USERNAME, SHARED_INBOX, false, true, false, false)).thenReturn(original);
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress("testuser1@example.com");
    when(userEmailSettingService.getUserEmailSetting(USERNAME)).thenReturn(setting);
  }

  /**
   * The four sending tools, from Alice's mailbox, in the name {@code identity} names.
   *
   * @param identity the argument
   * @return one call per tool, each answering the outcome
   */
  private List<java.util.concurrent.Callable<String>> theFourSendsFromAlicesMailbox(String identity) {
    return List.of(() -> emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, OWNER_MAILBOX, identity, null),
                   () -> emailMcpTool.replyEmail(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), identity),
                   () -> emailMcpTool.replyAll(null, "<p>x</p>", OWNER_MAILBOX, EMAIL_ID, List.of("carol@acme.com"), List.of("dave@acme.com"), identity),
                   () -> emailMcpTool.forwardEmail(null, List.of("bob@acme.com"), null, null, OWNER_MAILBOX, EMAIL_ID, identity));
  }

  /**
   * With no identity, an empty one or "me", every sending tool writes in the user's own
   * name -- even from a mailbox whose owner lets them write as her: the service's
   * 3-argument send, which cannot write in anyone else's, and never the 4-argument one.
   * The agent never gets the owner's name by leaving the argument out.
   */
  @Test
  void anOmittedIdentityOrMeSendsInTheUsersOwnNameEvenWhereTheOwnerAllowsMore() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    givenAMailInAlicesInbox();
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L))).thenReturn(OwnerCopy.FILED);
    java.util.List<String> identities = new java.util.ArrayList<>(java.util.Arrays.asList(null, "", "  ", "me"));
    for (String identity : identities) {
      for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox(identity)) {
        String outcome = send.call();
        assertTrue(outcome.contains("from the mailbox of Alice Martin (alice@acme.com), sent from your own address"), outcome);
      }
    }
    verify(emailBoxService, times(16)).sendEmail(any(Email.class), eq(USERNAME), eq(100L));
    verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any(), any());
  }

  /**
   * owner_on_behalf and owner reach the service's guard in the shape they name -- on her
   * behalf, as her -- with the share the mailbox resolved to, and the outcome says in
   * whose name the mail left. A reply-all as the owner still never copies the owner.
   */
  @Test
  void anOwnersIdentityGoesToTheGuardInTheShapeItNamesAndTheOutcomeSaysIt() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    givenAMailInAlicesInbox();
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L), any())).thenReturn(OwnerCopy.FILED);

    for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox("owner_on_behalf")) {
      String outcome = send.call();
      assertTrue(outcome.contains("sent on behalf of Alice Martin (alice@acme.com): it shows them as its author and you as its sender"),
                 outcome);
      assertFalse(outcome.contains("your own address"), outcome);
    }
    verify(emailBoxService, times(4)).sendEmail(any(Email.class), eq(USERNAME), eq(100L), eq("ON_BEHALF"));

    for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox("owner")) {
      String outcome = send.call();
      assertTrue(outcome.contains("sent as Alice Martin (alice@acme.com): it shows them as its author and does not name you"), outcome);
    }
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService, times(4)).sendEmail(sent.capture(), eq(USERNAME), eq(100L), eq("AS"));
    Email replyAll = sent.getAllValues().get(2);
    assertEquals(List.of("dave@acme.com"), replyAll.getCc().stream().map(EmailRecipient::getAddress).toList());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
  }

  /**
   * EXO-93774 -- a mail in the owner's name never asks for a read receipt, even when the
   * agent asks for one, and the outcome says why.
   */
  @Test
  void aMailInTheOwnersNameAsksForNoReadReceipt() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L), any())).thenReturn(OwnerCopy.FILED);

    String outcome = emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, OWNER_MAILBOX, "owner", Boolean.TRUE);

    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(USERNAME), eq(100L), eq("AS"));
    assertFalse(sent.getValue().isReadReceiptRequested());
    assertTrue(outcome.contains("a mail in the owner's name never does"), outcome);
  }

  /**
   * An owner's identity with no mailbox names nobody's name: refused before anything is
   * read or sent, on every sending tool -- never sent in the user's own name instead.
   */
  @Test
  void anOwnersIdentityWithoutAMailboxIsRefusedAndNothingIsSent() {
    for (String identity : List.of("owner", "owner_on_behalf")) {
      List<org.junit.jupiter.api.function.Executable> calls =
                                                            List.of(() -> emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, null, identity, null),
                                                                    () -> emailMcpTool.replyEmail(REMOTE_ID, "<p>x</p>", null, null, List.of("bob@acme.com"), identity),
                                                                    () -> emailMcpTool.replyAll(REMOTE_ID, "<p>x</p>", null, null, List.of("bob@acme.com"), List.of(), identity),
                                                                    () -> emailMcpTool.forwardEmail(REMOTE_ID, List.of("bob@acme.com"), null, null, "", null, identity));
      for (org.junit.jupiter.api.function.Executable call : calls) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, call);
        assertTrue(refused.getMessage().startsWith("Nothing was sent: identity " + identity + " names the owner of a shared mailbox"),
                   refused.getMessage());
      }
    }
    Mockito.verifyNoInteractions(emailBoxService, emailDelegationService);
  }

  /**
   * The approval card shows the identity as the agent wrote it, so only the three words
   * themselves are read: another case, surrounding blanks, a mode name, a synonym, markup
   * or an invisible character are refused, and nothing is read or sent -- the card never
   * shows one word while the server reads another.
   */
  @Test
  void anIdentityThatIsNotExactlyOneOfTheThreeWordsIsRefused() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    for (String identity : List.of("Owner", "OWNER", " owner", "owner ", "AS", "ON_BEHALF", "as", "on_behalf", "alice@acme.com",
                                   "<b>owner</b>", "​me", " ", "ME", "self")) {
      for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox(identity)) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, send::call, identity);
        assertTrue(refused.getMessage().startsWith("Nothing was sent: identity must be me, owner_on_behalf or owner, exactly"),
                   refused.getMessage());
      }
    }
    Mockito.verifyNoInteractions(emailBoxService);
  }

  /**
   * A shape the owner's consent does not cover is refused in words naming her, saying what
   * she does allow, and telling the agent to ask the user before any send in their own
   * name -- the tool never falls back on it by itself.
   */
  @Test
  void aShapeTheOwnerDoesNotAllowIsRefusedInWordsAndNeverSentInTheUsersName() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF);
    givenAMailInAlicesInbox();
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L), eq("AS"))).thenThrow(new SendModeMissingException(SendMode.AS));
    when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L), eq("ON_BEHALF"))).thenThrow(new SendModeMissingException(SendMode.ON_BEHALF));

    for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox("owner")) {
      IllegalAccessException refused = assertThrows(IllegalAccessException.class, send::call);
      assertEquals("Nothing was sent: Alice Martin (alice@acme.com) does not let you write as them (they let you write on their "
          + "behalf: identity owner_on_behalf). It can be sent in the user's own name instead (identity me) -- ask the user, and have "
          + "them approve again with that identity shown.", refused.getMessage());
      assertTrue(refused.getCause() instanceof SendModeMissingException);
    }
    for (java.util.concurrent.Callable<String> send : theFourSendsFromAlicesMailbox("owner_on_behalf")) {
      IllegalAccessException refused = assertThrows(IllegalAccessException.class, send::call);
      assertTrue(refused.getMessage().startsWith("Nothing was sent: Alice Martin (alice@acme.com) does not let you write on their behalf."),
                 refused.getMessage());
    }
    verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any());
    verify(emailBoxService, never()).sendEmail(any(Email.class), any());
  }

  /**
   * A shape the owner allows but that cannot be used now -- switched off, not declared for
   * the connector, refused by the owner's mail server -- is said by its cause, and the
   * mail is never sent in the user's own name instead.
   */
  @Test
  void aShapeThatCannotBeUsedNowIsSaidByItsCause() throws Exception {
    givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    Map<String, String> causes = Map.of(EmailDelegationService.SEND_MODE_DISABLED_MESSAGE,
                                        "Nothing was sent: writing in another person's name is switched off by the administrator.",
                                        EmailDelegationService.SEND_MODE_UNSUPPORTED_MESSAGE,
                                        "Nothing was sent: the mail server of Alice Martin (alice@acme.com) does not accept a mail written as them",
                                        SendModeUnavailableException.REFUSED_BY_SERVER,
                                        "Nothing was sent: the mail server of Alice Martin (alice@acme.com) refused a mail in their name");
    for (Map.Entry<String, String> cause : causes.entrySet()) {
      Mockito.reset(emailBoxService);
      when(emailBoxService.sendEmail(any(Email.class), eq(USERNAME), eq(100L), eq("AS"))).thenThrow(new SendModeUnavailableException(cause.getKey()));
      IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                      () -> emailMcpTool.sendEmail(List.of("bob@acme.com"), "Hi", "<p>x</p>", null, null, OWNER_MAILBOX, "owner", null));
      assertTrue(refused.getMessage().startsWith(cause.getValue()), refused.getMessage());
      assertTrue(refused.getMessage().endsWith("(identity me) -- ask the user, and have them approve again with that identity shown."),
                 refused.getMessage());
      verify(emailBoxService, never()).sendEmail(any(Email.class), any(), any());
    }
  }

  /**
   * The shared mailboxes list, per mailbox, the identities a mail may go out under
   * besides the user's own, in the tools' own words; none when the owner allows none.
   */
  @Test
  void theSharedMailboxesSayInWhichNamesAMailMayGoOut() throws Exception {
    SharedMailboxEntry both = givenAliceSharesWithSendModes(SendMode.ON_BEHALF, SendMode.AS);
    SharedMailboxEntry onBehalf = new SharedMailboxEntry(101L, "bob", "Bob", "bob@acme.com", DelegationPreset.READER, "lrs", Map.of(),
                                                         "CUSTOM:7", 0, List.of(), true, false, List.of(SendMode.ON_BEHALF));
    when(emailDelegationService.getUsableSharedMailboxes(USERNAME)).thenReturn(List.of(both, onBehalf, aliceShare()));

    List<SharedMailboxModel> mailboxes = emailMcpTool.listSharedMailboxes();

    assertEquals(List.of("owner_on_behalf", "owner"), mailboxes.get(0).getSendModes());
    assertEquals(List.of("owner_on_behalf"), mailboxes.get(1).getSendModes());
    assertEquals(List.of(), mailboxes.get(2).getSendModes());
    assertTrue(new ObjectMapper().writeValueAsString(mailboxes.get(0)).contains("\"send_modes\":[\"owner_on_behalf\",\"owner\"]"));
  }
}
