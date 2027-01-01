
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

package org.exoplatform.emailConnector.rest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureWebMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import org.exoplatform.commons.exception.ObjectNotFoundException;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.exception.SendModeUnavailableException;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.exception.ReadReceiptConflictException;
import org.exoplatform.emailConnector.exception.ScheduledSendConflictException;
import org.exoplatform.emailConnector.model.OwnerCopy;
import org.exoplatform.emailConnector.model.ReadReceiptAction;
import org.exoplatform.emailConnector.model.ReadReceiptPrompt;
import org.exoplatform.emailConnector.model.ReadReceiptState;
import org.exoplatform.emailConnector.service.EmailSecurityService;
import org.exoplatform.emailConnector.service.ReadReceiptService;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.FavoriteRemoval;
import org.exoplatform.emailConnector.model.ScheduledEmail;
import org.exoplatform.emailConnector.model.UndoableSend;
import org.exoplatform.emailConnector.model.ScheduledSendStatus;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailCategory;
import org.exoplatform.emailConnector.model.EmailSearchCriteria;
import org.exoplatform.emailConnector.model.EmailSearchResult;
import org.exoplatform.emailConnector.model.EmailSearchResultPage;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.DraftMailbox;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.ForwardedAttachments;
import org.exoplatform.emailConnector.model.KeptDraft;
import org.exoplatform.emailConnector.model.KeptDraftFile;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MailFolderView;
import org.exoplatform.emailConnector.model.MailboxRights;
import org.exoplatform.emailConnector.model.RestoreOutcome;
import org.exoplatform.emailConnector.model.ThreadAiSummary;
import org.exoplatform.emailConnector.rest.model.ScheduleRequest;
import org.exoplatform.emailConnector.service.EmailBoxService;
import org.exoplatform.emailConnector.service.EmailScheduledSendService;

import io.meeds.spring.web.security.PortalAuthenticationManager;
import io.meeds.spring.web.security.WebSecurityConfiguration;

import jakarta.servlet.Filter;
import lombok.SneakyThrows;

@SpringBootTest(classes = { EmailBoxRest.class, PortalAuthenticationManager.class })
@ContextConfiguration(classes = { WebSecurityConfiguration.class })
@TestPropertySource(properties = "spring.jackson.deserialization.fail-on-null-for-primitives=false")
@AutoConfigureWebMvc
@AutoConfigureMockMvc(addFilters = false)
@ExtendWith(MockitoExtension.class)
public class EmailBoxRestTest {

  private static final String EMAIL_BOX_PATH = "/email-box";  // NOSONAR

  private static final String SIMPLE_USER    = "simple";

  private static final String TEST_PASSWORD  = "testPassword";

  /** The Cache-Control a mail read answers with, on a 200 and on a 304 alike. */
  private static final String READ_CACHE_CONTROL = "no-cache, private";

  static final ObjectMapper   OBJECT_MAPPER;

  static {
    // Workaround when Jackson is defined in shared library with different
    // version and without artifact jackson-datatype-jsr310
    OBJECT_MAPPER = JsonMapper.builder()
                              .configure(JsonReadFeature.ALLOW_MISSING_VALUES, true)
                              .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                              .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                              .build();
    OBJECT_MAPPER.registerModule(new JavaTimeModule());
  }

  @MockitoBean
  private EmailBoxService       emailBoxService;

  @MockitoBean
  private EmailScheduledSendService emailScheduledSendService;

  @MockitoBean
  private ReadReceiptService    readReceiptService;

  @MockitoBean
  private EmailSecurityService  emailSecurityService;

  @Autowired
  private SecurityFilterChain   filterChain;

  @Autowired
  private WebApplicationContext context;

  private MockMvc               mockMvc;

  @BeforeEach
  void setup() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filterChain.getFilters().toArray(new Filter[0])).build();
  }

  @Test
  void getEmailBox() throws Exception {
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH).with(testSimpleUser()));
    response.andExpect(status().isOk());
  }

  /**
   * The listing takes a folder key of a mailbox somebody shared with the caller exactly
   * as it takes one of their own: the key is a folder-registry id, and whose mailbox
   * that folder belongs to is the service's to answer -- the transport neither knows
   * nor checks (EXO-90499).
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void theListingTakesADelegatedFolderKey() throws Exception {
    mockMvc.perform(get(EMAIL_BOX_PATH).param("folder", "CUSTOM:8").with(testSimpleUser())).andExpect(status().isOk());

    verify(emailBoxService).getEmailBox(SIMPLE_USER, "CUSTOM:8", false);
  }

  /**
   * A write the mail server does not let the caller make in a shared mailbox answers
   * <b>403 with the missing right's code</b>, not a bare refusal: the REST layer maps
   * {@code IllegalAccessException} to 403 (EXO-90627), and what the delegated
   * subclass adds is the message the interface needs to say WHICH right is missing and
   * to correct chrome that went stale (EXO-90499).
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aWriteTheShareDoesNotAllowAnswersTheMissingRightsCode() throws Exception {
    when(emailBoxService.updateEmailReadStatus(anyList(), anyString(), anyString(), anyBoolean(), anyBoolean()))
                                                                                                               .thenThrow(new MailboxRightMissingException(MailboxRights.KEEP_SEEN));

    mockMvc.perform(patch(EMAIL_BOX_PATH).param("readStatus", "true")
                                         .param("folder", "CUSTOM:8")
                                         .contentType(MediaType.APPLICATION_JSON)
                                         .content("[1212]")
                                         .with(testSimpleUser()))
           .andExpect(status().isForbidden())
           .andExpect(status().reason(MailboxRightMissingException.CODE_PREFIX + "s"));
  }

  /**
   * A share that has been withdrawn while the drawer was open is <b>410 Gone</b> with
   * its own code -- a different answer from "you may not do that", because the client's
   * next move is different: go back to the caller's own mailbox rather than re-offer
   * the action (EXO-90499).
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aWithdrawnShareAnswersGone() throws Exception {
    when(emailBoxService.getEmailBox(anyString(), anyString(), anyBoolean()))
                                                                            .thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));

    mockMvc.perform(get(EMAIL_BOX_PATH).param("folder", "CUSTOM:8").with(testSimpleUser()))
           .andExpect(status().isGone())
           .andExpect(status().reason(DelegationRevokedException.REVOKED));
  }

  /**
   * EXO-90590 -- the mail drawer's search box in a shared mailbox whose share was
   * withdrawn meanwhile is <b>410 Gone</b> with the share's code, as the listing is, so
   * the drawer leaves that mailbox and says why rather than showing a failed search.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aSearchInAWithdrawnShareAnswersGone() throws Exception {
    when(emailBoxService.searchEmails(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt()))
                                                                                                .thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("query", "budget").param("folder", "CUSTOM:8").with(testSimpleUser()))
           .andExpect(status().isGone())
           .andExpect(status().reason(DelegationRevokedException.REVOKED));
  }

  /**
   * EXO-90838 -- every criterion of the advanced search reaches the service as sent,
   * the days read as yyyy-MM-dd, and a day in any other form reaches it marked invalid:
   * the service refuses it once the caller's access is checked, so a refusal answers
   * first (RestRefusalStatusTest).
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void theAdvancedSearchCriteriaReachTheService() throws Exception {
    when(emailBoxService.searchEmails(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt()))
                                                                                                .thenReturn(new EmailSearchResultPage(List.of(), 0));

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("query", "report")
                                                   .param("from", "carol")
                                                   .param("to", "dave")
                                                   .param("words", "budget")
                                                   .param("after", "2026-10-01")
                                                   .param("before", "2026-10-31")
                                                   .param("attachment", "true")
                                                   .param("unread", "true")
                                                   .param("favorites", "true")
                                                   .param("sinceDays", "30")
                                                   .param("categoryIds", "11", "12")
                                                   .param("attachmentTypes", "PDF", "VIDEO")
                                                   .param("attachmentName", "contract")
                                                   .param("folder", "SENT")
                                                   .param("limit", "7")
                                                   .with(testSimpleUser()))
           .andExpect(status().isOk());

    ArgumentCaptor<EmailSearchCriteria> sent = ArgumentCaptor.forClass(EmailSearchCriteria.class);
    verify(emailBoxService).searchEmails(eq(SIMPLE_USER), sent.capture(), eq("SENT"), eq(7));
    assertEquals(List.of(11L, 12L), sent.getValue().getCategoryIds(), "EXO-90888 -- the categories, as sent");
    assertEquals(List.of("PDF", "VIDEO"), sent.getValue().getAttachmentTypes(), "EXO-90910 -- the kinds, as sent");
    assertEquals("contract", sent.getValue().getAttachmentName(), "EXO-90910 -- the file name, as sent");
    EmailSearchCriteria criteria = sent.getValue();
    assertEquals("report", criteria.getQuery());
    assertEquals("carol", criteria.getFrom());
    assertEquals("dave", criteria.getTo());
    assertEquals("budget", criteria.getWords());
    assertEquals(LocalDate.of(2026, 10, 1), criteria.getAfter());
    assertEquals(LocalDate.of(2026, 10, 31), criteria.getBefore());
    assertTrue(criteria.isAttachmentsOnly());
    assertTrue(criteria.isUnreadOnly());
    assertTrue(criteria.isFavoritesOnly());
    assertEquals(30, criteria.getSinceDays());

    assertFalse(criteria.isInvalidDay());

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("query", "report").param("before", "01/10/2026").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailBoxService, times(1)).searchEmails(eq(SIMPLE_USER), sent.capture(), eq("INBOX"), eq(20));
    assertTrue(sent.getValue().isInvalidDay(), "a day that is not one is marked for the service to refuse");
    assertNull(sent.getValue().getBefore());

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("query", "report").param("after", "2026-13-01").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailBoxService, times(2)).searchEmails(eq(SIMPLE_USER), sent.capture(), eq("INBOX"), eq(20));
    assertTrue(sent.getValue().isInvalidDay(), "the first day too");
    assertNull(sent.getValue().getAfter());
  }

  /**
   * EXO-90838 -- the search of eXo's copy of one folder takes every criterion the server
   * search takes and hands them to the service as sent, the cached-search route of the
   * platform's unified search untouched; a refusal answers 403, a withdrawn share 410, a
   * folder that cannot be searched 400 with its code.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void theCachedFolderSearchTakesEveryCriterion() throws Exception {
    EmailSearchResultPage answer = new EmailSearchResultPage(List.of(), 0);
    when(emailBoxService.searchCachedFolder(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt())).thenReturn(answer);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/local").param("query", "report")
                                                         .param("from", "carol")
                                                         .param("to", "dave")
                                                         .param("words", "budget")
                                                         .param("after", "2026-10-01")
                                                         .param("before", "nope")
                                                         .param("attachment", "true")
                                                         .param("unread", "true")
                                                         .param("favorites", "true")
                                                         .param("sinceDays", "30")
                                                         .param("categoryIds", "11,12")
                                                         .param("attachmentTypes", "SPREADSHEET,ARCHIVE")
                                                         .param("attachmentName", "q3_100%")
                                                         .param("folder", "SENT")
                                                         .param("limit", "7")
                                                         .with(testSimpleUser()))
           .andExpect(status().isOk());

    ArgumentCaptor<EmailSearchCriteria> sent = ArgumentCaptor.forClass(EmailSearchCriteria.class);
    verify(emailBoxService).searchCachedFolder(eq(SIMPLE_USER), sent.capture(), eq("SENT"), eq(7));
    assertEquals(List.of(11L, 12L), sent.getValue().getCategoryIds(), "EXO-90888 -- the categories, as the drawer sends them");
    assertEquals(List.of("SPREADSHEET", "ARCHIVE"), sent.getValue().getAttachmentTypes(), "EXO-90910 -- the kinds, comma-separated");
    assertEquals("q3_100%", sent.getValue().getAttachmentName(), "EXO-90910 -- the file name, untouched");
    EmailSearchCriteria criteria = sent.getValue();
    assertEquals("report", criteria.getQuery());
    assertEquals("carol", criteria.getFrom());
    assertEquals("dave", criteria.getTo());
    assertEquals("budget", criteria.getWords());
    assertEquals(LocalDate.of(2026, 10, 1), criteria.getAfter());
    assertNull(criteria.getBefore());
    assertTrue(criteria.isInvalidDay(), "a malformed day is left to the service to refuse, after the access check");
    assertTrue(criteria.isAttachmentsOnly());
    assertTrue(criteria.isUnreadOnly());
    assertTrue(criteria.isFavoritesOnly());
    assertEquals(30, criteria.getSinceDays());
    verify(emailBoxService, never()).searchEmails(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt());
    verify(emailBoxService, never()).searchCachedEmails(anyString(), any(), anyBoolean(), anyInt());

    when(emailBoxService.searchCachedFolder(anyString(), any(EmailSearchCriteria.class), eq("CUSTOM:9"), anyInt()))
                                                                                                          .thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/local").param("words", "x").param("folder", "CUSTOM:9").with(testSimpleUser()))
           .andExpect(status().isGone());
    when(emailBoxService.searchCachedFolder(anyString(), any(EmailSearchCriteria.class), eq("TRASH"), anyInt()))
                                                                                                       .thenThrow(new IllegalArgumentException("emailConnector.folder.notBrowsable"));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/local").param("words", "x").param("folder", "TRASH").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.notBrowsable"));
    when(emailBoxService.searchCachedFolder(anyString(), any(EmailSearchCriteria.class), eq("ARCHIVE"), anyInt()))
                                                                                                         .thenThrow(new IllegalAccessException("no"));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/local").param("words", "x").param("folder", "ARCHIVE").with(testSimpleUser()))
           .andExpect(status().isForbidden());
  }

  /**
   * EXO-90910 -- an attachment kind the service does not know, or a file name past its
   * bound, answers 400 with its code on both search routes.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aBadAttachmentCriterionAnswersBadRequestWithItsCode() throws Exception {
    when(emailBoxService.searchEmails(anyString(),
                                      argThat(criteria -> criteria != null && criteria.getAttachmentTypes() != null),
                                      anyString(),
                                      anyInt())).thenThrow(new IllegalArgumentException("emailConnector.search.invalidAttachmentType"));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("attachmentTypes", "EXE").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("emailConnector.search.invalidAttachmentType"));
    when(emailBoxService.searchCachedFolder(anyString(),
                                            argThat(criteria -> criteria != null && criteria.getAttachmentName() != null),
                                            anyString(),
                                            anyInt())).thenThrow(new IllegalArgumentException("emailConnector.search.attachmentNameTooLong"));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/local").param("attachmentName", "x".repeat(101)).with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("emailConnector.search.attachmentNameTooLong"));
  }

  /**
   * EXO-90838 -- the search the unified search and the drawer's search box already send
   * carries no advanced criterion: none of them is set by default.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aPlainSearchCarriesNoAdvancedCriterion() throws Exception {
    when(emailBoxService.searchEmails(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt()))
                                                                                                .thenReturn(new EmailSearchResultPage(List.of(), 0));

    mockMvc.perform(get(EMAIL_BOX_PATH + "/search").param("query", "report").with(testSimpleUser())).andExpect(status().isOk());

    ArgumentCaptor<EmailSearchCriteria> sent = ArgumentCaptor.forClass(EmailSearchCriteria.class);
    verify(emailBoxService).searchEmails(eq(SIMPLE_USER), sent.capture(), eq("INBOX"), eq(20));
    EmailSearchCriteria expected = new EmailSearchCriteria();
    expected.setQuery("report");
    assertEquals(expected, sent.getValue());
  }

  /**
   * EXO-90882 -- the mail drawer's two searches, of the mail server and of eXo's copy,
   * have their hits given for the caller what the folder list's row carries, and answer
   * it: the content and the conversation's size of a hit given them, nothing at all of
   * the fields of a hit left as it came -- so it does not erase what a listed row of the
   * same mail shows. The unified search's read is left as it is.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void theDrawersSearchesGiveTheirHitsTheListedRowsData() throws Exception {
    EmailSearchResult cached = new EmailSearchResult(41L, "INBOX", "Budget", null, new Date(), false, false, true, null, 7L);
    EmailSearchResult notCached = new EmailSearchResult(42L, "INBOX", "Budget too", null, new Date(), false, false, false, null, null);
    List<EmailSearchResult> hits = List.of(cached, notCached);
    when(emailBoxService.searchEmails(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt()))
                                                                                                .thenReturn(new EmailSearchResultPage(hits, 2));
    when(emailBoxService.searchCachedFolder(anyString(), any(EmailSearchCriteria.class), anyString(), anyInt()))
                                                                                                      .thenReturn(new EmailSearchResultPage(hits, 2));
    EmailAttachment attachment = new EmailAttachment();
    attachment.setName("figures.xlsx");
    doAnswer(invocation -> {
      List<EmailSearchResult> rows = invocation.getArgument(1);
      rows.get(0).setContent(new EmailContent(null, "The figures", List.of(attachment)));
      rows.get(0).setThreadCount(4);
      rows.get(0).setThreadHasDraft(false);
      return null;
    }).when(emailBoxService).decorateListedRows(eq(SIMPLE_USER), any());

    for (String path : List.of("/search", "/search/local")) {
      mockMvc.perform(get(EMAIL_BOX_PATH + path).param("query", "budget").with(testSimpleUser()))
             .andExpect(status().isOk())
             .andExpect(jsonPath("$.results[0].content.excerpt").value("The figures"))
             .andExpect(jsonPath("$.results[0].content.attachments[0].name").value("figures.xlsx"))
             .andExpect(jsonPath("$.results[0].threadCount").value(4))
             .andExpect(jsonPath("$.results[0].threadHasDraft").value(false))
             .andExpect(jsonPath("$.results[1].subject").value("Budget too"))
             .andExpect(jsonPath("$.results[1]", not(hasKey("content"))))
             .andExpect(jsonPath("$.results[1]", not(hasKey("threadCount"))))
             .andExpect(jsonPath("$.results[1]", not(hasKey("threadHasDraft"))));
    }
    verify(emailBoxService, times(2)).decorateListedRows(SIMPLE_USER, hits);

    when(emailBoxService.searchCachedEmails(SIMPLE_USER, "budget", false, 5)).thenReturn(new EmailSearchResultPage(hits, 2));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/cached?q=budget").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService, times(2)).decorateListedRows(anyString(), any());
  }

  @Test
  void synchronizeUserEmails() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/synchronization").with(testSimpleUser()));
    response.andExpect(status().isOk());
  }

  @Test
  void broadcastAccessWebmail() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/webmail/broadcast").with(testSimpleUser()));
    verify(emailBoxService).broadcastAccessWebmail(SIMPLE_USER);
    response.andExpect(status().isOk());
  }

  /**
   * EXO-90414: an explicit read counts as an opening, as it always has; a read the
   * reader made on its own (broadcast=false) does not, on the full answer or on the
   * not-modified one.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void getRemoteEmailByIdBroadcastsTheOpeningUnlessAskedNotTo() throws Exception {
    Email email = new Email();
    email.setId(7L);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(anyLong(), anyString(), anyString(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
      .thenReturn(email);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getEmailByMailRemoteIdAndUserId(7L, SIMPLE_USER, "INBOX", true, true, true, true);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").param("broadcast", "false").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getEmailByMailRemoteIdAndUserId(7L, SIMPLE_USER, "INBOX", true, true, true, false);

    String eTag = readETag(7L, false, 0, email);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").param("broadcast", "false").header("If-None-Match", eTag).with(testSimpleUser()))
           .andExpect(status().isNotModified());
    verify(emailBoxService, times(2)).getEmailByMailRemoteIdAndUserId(7L, SIMPLE_USER, "INBOX", true, true, true, false);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", eTag).with(testSimpleUser()))
           .andExpect(status().isNotModified());
    verify(emailBoxService, times(2)).getEmailByMailRemoteIdAndUserId(7L, SIMPLE_USER, "INBOX", true, true, true, true);
    verify(emailBoxService, never()).broadcastOpenEmail(anyString());
  }

  /**
   * A read answers 304 only while the message is the one the caller holds: its row
   * carries no update date, so a read flag, a star, a read-receipt answer or a row
   * rebuilt under the same UID each answer 200 with a new eTag.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void aChangedMessageIsNeverAnsweredNotModified() throws Exception {
    Email email = new Email();
    email.setId(7L);
    email.setMailRemoteId(7L);
    email.setFolder("INBOX");
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(anyLong(), anyString(), anyString(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
      .thenReturn(email);

    String held = mockMvc.perform(get(EMAIL_BOX_PATH + "/7").with(testSimpleUser()))
                         .andExpect(status().isOk())
                         .andExpect(header().string(HttpHeaders.CACHE_CONTROL, READ_CACHE_CONTROL))
                         .andReturn()
                         .getResponse()
                         .getHeader(HttpHeaders.ETAG);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", held).with(testSimpleUser()))
           .andExpect(status().isNotModified())
           .andExpect(header().string(HttpHeaders.CACHE_CONTROL, READ_CACHE_CONTROL));

    email.setRead(true);
    held = assertReadAnswersAFreshCopy(held);

    email.setStarred(true);
    held = assertReadAnswersAFreshCopy(held);

    doAnswer(invocation -> {
      invocation.<Email> getArgument(0).setReadReceiptAnswer(ReadReceiptState.SENT);
      return null;
    }).when(readReceiptService).decorate(any(Email.class), anyString());
    held = assertReadAnswersAFreshCopy(held);

    email.setId(8L);
    assertReadAnswersAFreshCopy(held);
  }

  private String assertReadAnswersAFreshCopy(String held) throws Exception {
    String fresh = mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", held).with(testSimpleUser()))
                          .andExpect(status().isOk())
                          .andExpect(header().string(HttpHeaders.CACHE_CONTROL, READ_CACHE_CONTROL))
                          .andReturn()
                          .getResponse()
                          .getHeader(HttpHeaders.ETAG);
    assertNotEquals(held, fresh);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", fresh).with(testSimpleUser()))
           .andExpect(status().isNotModified())
           .andExpect(header().string(HttpHeaders.CACHE_CONTROL, READ_CACHE_CONTROL));
    return fresh;
  }

  private static String readETag(long mailRemoteId, boolean remoteContent, int settingsFingerprint, Email email) {
    return "\"" + java.util.Objects.hash(mailRemoteId, "INBOX", SIMPLE_USER, remoteContent, settingsFingerprint, email) + "\"";
  }

  /**
   * EXO-90841: every read the reader renders is prepared for display -- cleaned, its
   * remote content held back unless asked for -- and asking for it is explicit. A copy
   * cached with remote content held back is not confirmed once the caller asked for it,
   * or changed their choices (the setting fingerprint is part of the validator).
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void readsArePreparedForDisplayAndRemoteContentIsAskedForExplicitly() throws Exception {
    Email email = new Email();
    email.setId(7L);
    when(emailBoxService.getEmailByMailRemoteIdAndUserId(anyLong(), anyString(), anyString(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
      .thenReturn(email);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailSecurityService).decorate(email, SIMPLE_USER, false);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").param("remoteContent", "true").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailSecurityService).decorate(email, SIMPLE_USER, true);

    String blockedTag = readETag(7L, false, 0, email);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").param("remoteContent", "true").header("If-None-Match", blockedTag).with(testSimpleUser()))
           .andExpect(status().isOk());
    when(emailSecurityService.settingsFingerprint(SIMPLE_USER)).thenReturn(42);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", blockedTag).with(testSimpleUser()))
           .andExpect(status().isOk());
    String trustedTag = readETag(7L, false, 42, email);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/7").header("If-None-Match", trustedTag).with(testSimpleUser()))
           .andExpect(status().isNotModified());

    List<Email> thread = List.of(email);
    when(emailBoxService.getThread("t-1", SIMPLE_USER, null)).thenReturn(thread);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/t-1").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailSecurityService).decorate(thread, SIMPLE_USER, false);
  }

  /**
   * EXO-90414: the deferred opening signal broadcasts once, for the acting user only,
   * and a user whose mailbox is not theirs to read is refused.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void broadcastOpenEmail() throws Exception {
    mockMvc.perform(post(EMAIL_BOX_PATH + "/open/broadcast").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).broadcastOpenEmail(SIMPLE_USER);

    doThrow(new IllegalAccessException("not allowed")).when(emailBoxService).broadcastOpenEmail(SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/open/broadcast").with(testSimpleUser())).andExpect(status().isForbidden());
  }

  @Test
  void updateEmailReadStatus() throws Exception {
    ResultActions response = mockMvc.perform(patch(EMAIL_BOX_PATH + "?readStatus=true").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    List<Long> emailIds = new ArrayList<Long>();
    response = mockMvc.perform(patch(EMAIL_BOX_PATH + "?readStatus=true").with(testSimpleUser())
                                                                         .content(asJsonString(emailIds))
                                                                         .contentType(MediaType.APPLICATION_JSON)
                                                                         .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    emailIds = List.of(123L, 456L, 789L);
    response = mockMvc.perform(patch(EMAIL_BOX_PATH + "?readStatus=true").with(testSimpleUser())
                                                                         .content(asJsonString(emailIds))
                                                                         .contentType(MediaType.APPLICATION_JSON)
                                                                         .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    verify(emailBoxService).updateEmailReadStatus(emailIds, SIMPLE_USER, MailFolder.INBOX, true, true);
    // And the row's own folder when it is not the inbox: a read flag pushed against the
    // wrong folder lands on whichever message carries that number there.
    mockMvc.perform(patch(EMAIL_BOX_PATH + "?readStatus=true&folder=ARCHIVE").with(testSimpleUser())
                                                                            .content(asJsonString(emailIds))
                                                                            .contentType(MediaType.APPLICATION_JSON)
                                                                            .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).updateEmailReadStatus(emailIds, SIMPLE_USER, MailFolder.ARCHIVE, true, true);
  }

  @Test
  void updateEmailStarredStatus() throws Exception {
    ResultActions response = mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    List<Long> emailIds = new ArrayList<Long>();
    response = mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true").with(testSimpleUser())
                                                                              .content(asJsonString(emailIds))
                                                                              .contentType(MediaType.APPLICATION_JSON)
                                                                              .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    emailIds = List.of(123L, 456L, 789L);
    // The count of remote failures is the one part of this endpoint's contract the front end
    // reads: it drives the rollback of the optimistic star. Pin the payload, not just the status.
    when(emailBoxService.updateEmailStarredStatus(emailIds, SIMPLE_USER, "INBOX", true, true)).thenReturn(2);
    response = mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true").with(testSimpleUser())
                                                                              .content(asJsonString(emailIds))
                                                                              .contentType(MediaType.APPLICATION_JSON)
                                                                              .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.failedUpdates").value(2));
    verify(emailBoxService).updateEmailStarredStatus(emailIds, SIMPLE_USER, "INBOX", true, true);
    // And the row's own folder when it is not the inbox: a star toggled in a user
    // folder is addressed there, where its UID means that message.
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=false&folder=CUSTOM:6").with(testSimpleUser())
                                                                                     .content(asJsonString(emailIds))
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:6", false, true);
  }

  /**
   * EXO-90550 -- the folder travels to the service, and its refusals keep their codes:
   * a shared folder the star is not offered in (its Trash, Spam or Drafts) is a 400, a
   * missing right a 403, a share gone a 410.
   */
  @Test
  void aStarInAFolderIsAddressedThereAndItsRefusalsKeepTheirCodes() throws Exception {
    List<Long> emailIds = List.of(7L);
    when(emailBoxService.updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:10", true, true)).thenReturn(0);
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true&folder=CUSTOM:10").with(testSimpleUser())
                                                                                    .content(asJsonString(emailIds))
                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                    .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:10", true, true);

    when(emailBoxService.updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:13", true, true))
        .thenThrow(new IllegalArgumentException("emailConnector.star.folderNotSupported"));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true&folder=CUSTOM:13").with(testSimpleUser())
                                                                                    .content(asJsonString(emailIds))
                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                    .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest());
    when(emailBoxService.updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:11", true, true))
        .thenThrow(new MailboxRightMissingException(MailboxRights.WRITE));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true&folder=CUSTOM:11").with(testSimpleUser())
                                                                                    .content(asJsonString(emailIds))
                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                    .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isForbidden());
    when(emailBoxService.updateEmailStarredStatus(emailIds, SIMPLE_USER, "CUSTOM:12", true, true))
        .thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/starred?starred=true&folder=CUSTOM:12").with(testSimpleUser())
                                                                                    .content(asJsonString(emailIds))
                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                    .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isGone());
  }

  /**
   * EXO-90551 -- a send from a shared mailbox names its share and answers what became of
   * the owner's copy; a share that is not the caller's is a 404 and one gone a 410,
   * nothing sent; a send from the caller's own mailbox answers no ownerCopy at all.
   */
  @Test
  void aSendFromASharedMailboxAnswersTheOwnersCopy() throws Exception {
    Email email = new Email();
    email.setTo(List.of(new EmailRecipient()));
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(5L), isNull())).thenReturn(OwnerCopy.FILED);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=5").with(testSimpleUser())
                                                                 .content(asJsonString(email))
                                                                 .contentType(MediaType.APPLICATION_JSON)
                                                                 .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.ownerCopy").value("FILED"));
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(6L), isNull())).thenThrow(new ObjectNotFoundException("emailConnector.delegation.notFound"));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=6").with(testSimpleUser())
                                                                 .content(asJsonString(email))
                                                                 .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isNotFound());
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(7L), isNull())).thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=7").with(testSimpleUser())
                                                                 .content(asJsonString(email))
                                                                 .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isGone());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send").with(testSimpleUser())
                                                  .content(asJsonString(email))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.ownerCopy").doesNotExist());
    // The composer's draft path answers the same (EXO-90551).
    when(emailBoxService.sendDraft(any(Email.class), eq(SIMPLE_USER), eq(5L), isNull())).thenReturn(OwnerCopy.SKIPPED);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/d1/send?delegationId=5").with(testSimpleUser())
                                                                           .content(asJsonString(email))
                                                                           .contentType(MediaType.APPLICATION_JSON)
                                                                           .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.ownerCopy").value("SKIPPED"));
    when(emailBoxService.sendDraft(any(Email.class), eq(SIMPLE_USER), eq(7L), isNull())).thenThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/d1/send?delegationId=7").with(testSimpleUser())
                                                                           .content(asJsonString(email))
                                                                           .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isGone());
  }

  /**
   * EXO-90583 -- the shape asked for a mail in the owner's name travels to the service
   * as the request spells it, beside the share; the guard's refusals come back with
   * their codes: 403 naming the shape the consent does not cover, 400 for a shape that
   * cannot be used -- the owner's server's refusal included -- on both send endpoints.
   */
  @Test
  void aSendInTheOwnersNameCarriesItsShapeAndItsRefusals() throws Exception {
    Email email = new Email();
    email.setTo(List.of(new EmailRecipient()));
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(5L), eq("ON_BEHALF"))).thenReturn(OwnerCopy.FILED);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=5&sendMode=ON_BEHALF").with(testSimpleUser())
                                                                                    .content(asJsonString(email))
                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                    .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.ownerCopy").value("FILED"));
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(6L), eq("AS"))).thenThrow(new SendModeMissingException(SendMode.AS));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=6&sendMode=AS").with(testSimpleUser())
                                                                             .content(asJsonString(email))
                                                                             .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isForbidden())
           .andExpect(status().reason("emailConnector.sendMode.missing.AS"));
    when(emailBoxService.sendEmail(any(Email.class), eq(SIMPLE_USER), eq(7L), eq("AS"))).thenThrow(new SendModeUnavailableException(SendModeUnavailableException.REFUSED_BY_SERVER));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/send?delegationId=7&sendMode=AS").with(testSimpleUser())
                                                                             .content(asJsonString(email))
                                                                             .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason(SendModeUnavailableException.REFUSED_BY_SERVER));
    when(emailBoxService.sendDraft(any(Email.class), eq(SIMPLE_USER), isNull(), eq("AS"))).thenThrow(new SendModeMissingException(SendMode.AS));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/d1/send?sendMode=AS").with(testSimpleUser())
                                                                        .content(asJsonString(email))
                                                                        .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isForbidden())
           .andExpect(status().reason("emailConnector.sendMode.missing.AS"));
    when(emailBoxService.sendDraft(any(Email.class), eq(SIMPLE_USER), eq(8L), eq("ON_BEHALF"))).thenThrow(new SendModeUnavailableException(SendModeUnavailableException.REFUSED_BY_SERVER));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/d1/send?delegationId=8&sendMode=ON_BEHALF").with(testSimpleUser())
                                                                                              .content(asJsonString(email))
                                                                                              .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason(SendModeUnavailableException.REFUSED_BY_SERVER));
  }

  @Test
  void deleteEmail() throws Exception {
    ResultActions response = mockMvc.perform(delete(EMAIL_BOX_PATH).with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    List<Long> emailIds = new ArrayList<Long>();
    response = mockMvc.perform(delete(EMAIL_BOX_PATH).with(testSimpleUser())
                                                     .content(asJsonString(emailIds))
                                                     .contentType(MediaType.APPLICATION_JSON)
                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    emailIds = List.of(123L, 456L, 789L);
    response = mockMvc.perform(delete(EMAIL_BOX_PATH).with(testSimpleUser())
                                                     .content(asJsonString(emailIds))
                                                     .contentType(MediaType.APPLICATION_JSON)
                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    // No folder on the query: the endpoint reads INBOX, which is what every client
    // written before the mailbox held other folders meant.
    verify(emailBoxService).deleteEmail(emailIds, SIMPLE_USER, MailFolder.INBOX);
  }

  /**
   * The folder travels from the caller to the service untouched — the whole of
   * EXO-89367 at this layer. A delete fired from the Sent list must reach the service
   * as SENT, or it is answered against the inbox, where that UID is another message.
   */
  @Test
  void deleteEmailCarriesTheRowsOwnFolder() throws Exception {
    List<Long> emailIds = List.of(123L);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "?folder=SENT").with(testSimpleUser())
                                                          .content(asJsonString(emailIds))
                                                          .contentType(MediaType.APPLICATION_JSON)
                                                          .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).deleteEmail(emailIds, SIMPLE_USER, MailFolder.SENT);
    verify(emailBoxService, never()).deleteEmail(anyList(), anyString(), eq(MailFolder.INBOX));
  }

  /**
   * A refusal by message code (a move between two mailboxes) is
   * a 400 carrying the code, never the 500 an uncaught refusal would be, on delete as on
   * archive.
   */
  @Test
  void aRefusalByMessageCodeIsABadRequest() throws Exception {
    List<Long> emailIds = List.of(123L);
    when(emailBoxService.deleteEmail(emailIds, SIMPLE_USER, "CUSTOM:8")).thenThrow(new IllegalArgumentException("emailConnector.folder.crossMailbox"));
    when(emailBoxService.archiveEmail(emailIds, SIMPLE_USER, "CUSTOM:8")).thenThrow(new IllegalArgumentException("emailConnector.folder.crossMailbox"));

    mockMvc.perform(delete(EMAIL_BOX_PATH + "?folder=CUSTOM:8").with(testSimpleUser())
                                                              .content(asJsonString(emailIds))
                                                              .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.crossMailbox"));
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/archive?folder=CUSTOM:8").with(testSimpleUser())
                                                                      .content(asJsonString(emailIds))
                                                                      .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.crossMailbox"));
  }

  /**
   * EXO-90548, live on Stalwart -- a shared mailbox with no Trash, Archive or Spam to
   * file into: the conversation delete and spam and the archive are 400s carrying the
   * missing destination's own code, which the interface can say.
   */
  @Test
  void aMissingSharedDestinationIsABadRequestWithItsOwnCode() throws Exception {
    List<Long> emailIds = List.of(123L);
    when(emailBoxService.deleteConversations(emailIds, SIMPLE_USER, "CUSTOM:8")).thenThrow(new IllegalArgumentException("emailConnector.delegation.noTrash"));
    when(emailBoxService.archiveEmail(emailIds, SIMPLE_USER, "CUSTOM:8")).thenThrow(new IllegalArgumentException("emailConnector.delegation.noArchive"));
    when(emailBoxService.markConversationsAsJunk(emailIds, SIMPLE_USER, "CUSTOM:8")).thenThrow(new IllegalArgumentException("emailConnector.delegation.noJunk"));

    mockMvc.perform(delete(EMAIL_BOX_PATH + "?folder=CUSTOM:8&conversation=true").with(testSimpleUser())
                                                                                .content(asJsonString(emailIds))
                                                                                .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("emailConnector.delegation.noTrash"));
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/archive?folder=CUSTOM:8").with(testSimpleUser())
                                                                      .content(asJsonString(emailIds))
                                                                      .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("emailConnector.delegation.noArchive"));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/junk?folder=CUSTOM:8&conversation=true").with(testSimpleUser())
                                                                                   .content(asJsonString(emailIds))
                                                                                   .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("emailConnector.delegation.noJunk"));
  }

  @Test
  void archiveEmail() throws Exception {
    ResultActions response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/archive").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    List<Long> emailIds = new ArrayList<Long>();
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/archive").with(testSimpleUser())
                                                                  .content(asJsonString(emailIds))
                                                                  .contentType(MediaType.APPLICATION_JSON)
                                                                  .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    emailIds = List.of(123L, 456L, 789L);
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/archive?folder=SENT").with(testSimpleUser())
                                                                  .content(asJsonString(emailIds))
                                                                  .contentType(MediaType.APPLICATION_JSON)
                                                                  .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    verify(emailBoxService).archiveEmail(emailIds, SIMPLE_USER, MailFolder.SENT);
  }

  /**
   * The two Trash actions are their OWN endpoints, not flags on the delete — which is
   * what this pins: the restore is a POST to /trash/restore and the permanent delete a
   * DELETE on /trash, and each reaches its own service method with the ids it was given.
   */
  @Test
  void restoreEmail() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/trash/restore").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/trash/restore").with(testSimpleUser())
                                                                     .content(asJsonString(new ArrayList<Long>()))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    List<Long> emailIds = List.of(123L, 456L);
    when(emailBoxService.restore(emailIds, SIMPLE_USER, MailFolder.TRASH)).thenReturn(new RestoreOutcome(0, List.of(456L)));
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/trash/restore").with(testSimpleUser())
                                                                     .content(asJsonString(emailIds))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk())
            .andExpect(jsonPath("$.failedRestores").value(0))
            // The answer says which ids went back to Sent rather than to the inbox
            // (EXO-89942): the client shows them there before the server lists them.
            .andExpect(jsonPath("$.restoredToSent[0]").value(456));
    verify(emailBoxService).restore(emailIds, SIMPLE_USER, MailFolder.TRASH);
    // A restore must never reach the permanent delete, whatever else changes here.
    verify(emailBoxService, never()).purgeEmail(anyList(), anyString());
  }

  /**
   * The conversation flag is what turns a delete of the listed ids into a delete of
   * their whole conversations, Sent half included (EXO-89942). Off, or omitted, the
   * endpoint reaches the single-message delete every earlier client meant.
   */
  @Test
  void deleteEmailWithTheConversationFlagReachesTheConversationDelete() throws Exception {
    List<Long> emailIds = List.of(123L);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "?conversation=true").with(testSimpleUser())
                                                                .content(asJsonString(emailIds))
                                                                .contentType(MediaType.APPLICATION_JSON)
                                                                .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).deleteConversations(emailIds, SIMPLE_USER, MailFolder.INBOX);
    verify(emailBoxService, never()).deleteEmail(anyList(), anyString(), anyString());

    mockMvc.perform(delete(EMAIL_BOX_PATH + "?folder=SENT&conversation=false").with(testSimpleUser())
                                                                             .content(asJsonString(emailIds))
                                                                             .contentType(MediaType.APPLICATION_JSON)
                                                                             .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).deleteEmail(emailIds, SIMPLE_USER, MailFolder.SENT);
    verify(emailBoxService, never()).deleteConversations(anyList(), anyString(), eq(MailFolder.SENT));
  }

  /**
   * The folder a conversation is read from travels to the service on both thread
   * reads (EXO-89942): opened from the Trash, the reader gets the Trash copies. Without
   * it the service reads the conversation as it always did.
   */
  @Test
  void theThreadReadsCarryTheFolderTheyAreReadFrom() throws Exception {
    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1?folder=TRASH").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getThread("thread-1", SIMPLE_USER, MailFolder.TRASH);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getThread("thread-1", SIMPLE_USER, null);

    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1/complete?folder=JUNK").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).completeThread("thread-1", SIMPLE_USER, MailFolder.JUNK);
  }

  /**
   * The same flag on "Mark as spam", with the same two outcomes.
   */
  @Test
  void markAsJunkWithTheConversationFlagReachesTheConversationJunk() throws Exception {
    List<Long> emailIds = List.of(123L);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").with(testSimpleUser())
                                                  .param("conversation", "true")
                                                  .content(asJsonString(emailIds))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).markConversationsAsJunk(emailIds, SIMPLE_USER, MailFolder.INBOX);
    verify(emailBoxService, never()).markAsJunk(anyList(), anyString(), anyString());
  }

  @Test
  void purgeEmail() throws Exception {
    ResultActions response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/trash").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/trash").with(testSimpleUser())
                                                                .content(asJsonString(new ArrayList<Long>()))
                                                                .contentType(MediaType.APPLICATION_JSON)
                                                                .accept(MediaType.APPLICATION_JSON));
    // An empty body is a 404, never "everything": there is no empty-the-trash here.
    response.andExpect(status().isNotFound());
    List<Long> emailIds = List.of(123L, 456L);
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/trash").with(testSimpleUser())
                                                                .content(asJsonString(emailIds))
                                                                .contentType(MediaType.APPLICATION_JSON)
                                                                .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    verify(emailBoxService).purgeEmail(emailIds, SIMPLE_USER);
    // And a permanent delete must never be answered by the ordinary one, which would
    // move the messages to the Trash they are already in and report success.
    verify(emailBoxService, never()).deleteEmail(anyList(), anyString(), anyString());
  }

  /**
   * "Mark as spam" is its own POST, folder-addressed exactly as the delete is, and
   * reaches its own service method — never the delete, never the archive: the three
   * take the same rows to three different fates, and a route that aliased one to
   * another would report success on the wrong outcome.
   */
  @Test
  void markAsJunk() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").with(testSimpleUser())
                                                             .content(asJsonString(new ArrayList<Long>()))
                                                             .contentType(MediaType.APPLICATION_JSON)
                                                             .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    List<Long> emailIds = List.of(123L, 456L);
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").with(testSimpleUser())
                                                             .content(asJsonString(emailIds))
                                                             .contentType(MediaType.APPLICATION_JSON)
                                                             .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    // INBOX when the folder is omitted, as for the delete.
    verify(emailBoxService).markAsJunk(emailIds, SIMPLE_USER, MailFolder.INBOX);
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").with(testSimpleUser())
                                                             .param("folder", MailFolder.SENT)
                                                             .content(asJsonString(emailIds))
                                                             .contentType(MediaType.APPLICATION_JSON)
                                                             .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    verify(emailBoxService).markAsJunk(emailIds, SIMPLE_USER, MailFolder.SENT);
    verify(emailBoxService, never()).deleteEmail(anyList(), anyString(), anyString());
    verify(emailBoxService, never()).archiveEmail(anyList(), anyString(), anyString());
  }

  /**
   * "Not spam" is the Junk folder's own restore, on its own route: the ids it takes
   * are numbered within the Junk folder, and the Trash restore addressed with them
   * would act on whatever message holds those numbers in the Trash.
   */
  @Test
  void restoreFromJunk() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk/restore").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk/restore").with(testSimpleUser())
                                                                     .content(asJsonString(new ArrayList<Long>()))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    List<Long> emailIds = List.of(123L, 456L);
    when(emailBoxService.restore(emailIds, SIMPLE_USER, MailFolder.JUNK)).thenReturn(new RestoreOutcome(1, List.of()));
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/junk/restore").with(testSimpleUser())
                                                                     .content(asJsonString(emailIds))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk())
            .andExpect(jsonPath("$.failedJunkRestores").value(1))
            .andExpect(jsonPath("$.restoredToSent").isEmpty());
    verify(emailBoxService).restore(emailIds, SIMPLE_USER, MailFolder.JUNK);
    verify(emailBoxService, never()).restore(anyList(), anyString(), eq(MailFolder.TRASH));
    verify(emailBoxService, never()).purgeEmail(anyList(), anyString());
  }

  @Test
  void sendEmail() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/send").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    Email email = new Email();
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/send").with(testSimpleUser())
                                                             .content(asJsonString(email))
                                                             .contentType(MediaType.APPLICATION_JSON)
                                                             .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
    email.setTo(List.of(new EmailRecipient()));
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/send").with(testSimpleUser())
                                                             .content(asJsonString(email))
                                                             .contentType(MediaType.APPLICATION_JSON)
                                                             .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
  }

  @Test
  void getFavoriteEmailById() throws Exception {
    // An id the drawer holds but the mailbox no longer has: the entry is dropped, not an error.
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser()));
    response.andExpect(status().isNotFound());
    verify(emailBoxService).getOwnedEmailById(121L, SIMPLE_USER);

    Email email = new Email();
    email.setId(121L);
    email.setSubject("Quarterly report");
    when(emailBoxService.getOwnedEmailById(121L, SIMPLE_USER)).thenReturn(email);
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser()));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(121)).andExpect(jsonPath("$.subject").value("Quarterly report"));

    // Somebody else's mail is reported missing rather than forbidden, so a favorite id
    // never confirms that the email exists.
    doThrow(IllegalAccessException.class).when(emailBoxService).getOwnedEmailById(anyLong(), anyString());
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser()));
    response.andExpect(status().isNotFound());
  }

  @Test
  void removeFavoriteEmail() throws Exception {
    // An id the mailbox no longer has, and somebody else's mail: both missing, never forbidden.
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser())).andExpect(status().isNotFound());
    Email favorite = new Email();
    favorite.setId(121L);
    when(emailBoxService.getOwnedEmailById(121L, SIMPLE_USER)).thenReturn(favorite);
    when(emailBoxService.unstarFavorite(favorite, SIMPLE_USER)).thenReturn(new FavoriteRemoval(1,
                                                                                               Map.of("CUSTOM:6", List.of(77L),
                                                                                                      MailFolder.INBOX, List.of(1212L))));

    mockMvc.perform(delete(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser()))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.failedUpdates").value(1))
           .andExpect(jsonPath("$.unstarred['CUSTOM:6'][0]").value(77))
           .andExpect(jsonPath("$.unstarred.INBOX[0]").value(1212));
    verify(emailBoxService).unstarFavorite(favorite, SIMPLE_USER);

    // A mailbox the caller cannot connect, and a mail server that cannot be reached.
    doThrow(IllegalAccessException.class).when(emailBoxService).unstarFavorite(favorite, SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser())).andExpect(status().isForbidden());
    doThrow(IllegalStateException.class).when(emailBoxService).unstarFavorite(favorite, SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser())).andExpect(status().isInternalServerError());

    doThrow(IllegalAccessException.class).when(emailBoxService).getOwnedEmailById(anyLong(), anyString());
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/favorites/121").with(testSimpleUser())).andExpect(status().isNotFound());
  }

  @Test
  void sendDraft() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
    Email draft = new Email();
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send").with(testSimpleUser())
                                                                           .content(asJsonString(draft))
                                                                           .contentType(MediaType.APPLICATION_JSON)
                                                                           .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isBadRequest());
    draft.setTo(List.of(mock(EmailRecipient.class)));
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send").with(testSimpleUser())
                                                                           .content(asJsonString(draft))
                                                                           .contentType(MediaType.APPLICATION_JSON)
                                                                           .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk());
    // The path names the draft, whatever the body claims.
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendDraft(sent.capture(), anyString(), isNull(), isNull());
    org.junit.jupiter.api.Assertions.assertEquals("draft-1", sent.getValue().getDraftLocalId());
  }

  @Test
  void sendDraftAnswersNotFoundForADraftThatIsGone() throws Exception {
    Email draft = new Email();
    draft.setTo(List.of(mock(EmailRecipient.class)));
    doThrow(new ObjectNotFoundException("emailConnector.drafts.send.gone")).when(emailBoxService)
                                                                          .sendDraft(any(Email.class), anyString(), isNull(), isNull());
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/gone/send").with(testSimpleUser())
                                                                                      .content(asJsonString(draft))
                                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                                      .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isNotFound());
  }

  @Test
  void getAttachmentByMailRemoteIdAnId() throws Exception {
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/attachments/2122121/2").with(testSimpleUser()));
    response.andExpect(status().isNotFound());
    EmailAttachment emailAttachment = mock(EmailAttachment.class);
    when(emailBoxService.getAttachmentByMailRemoteIdAnIdAndUserId(anyLong(),
                                                                  anyString(),
                                                                  anyString(),
                                                                  anyString())).thenReturn(emailAttachment);
    when(emailAttachment.getName()).thenReturn("attachment.pdf");
    when(emailAttachment.getMimeType()).thenReturn("application/pdf");
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/attachments/2122121/2").with(testSimpleUser()));
    response.andExpect(status().isOk());
  }

  @Test
  void searchCachedEmails() throws Exception {
    // The unified search bar's read. Its novel behaviour is the refusal: every other
    // caught IllegalAccessException in this controller becomes a 403, this one becomes
    // an EMPTY PAGE, because most users have no mailbox connected and the platform
    // asks every connector on every search.
    EmailSearchResult hit = new EmailSearchResult(121L,
                                                 "INBOX",
                                                 "Quarterly budget",
                                                 new EmailSender("Bob", "bob@example.com", null, null),
                                                 new Date(),
                                                 false,
                                                 true,
                                                 true,
                                                 "the budget is attached");
    when(emailBoxService.searchCachedEmails(SIMPLE_USER, "budget", false, 5)).thenReturn(new EmailSearchResultPage(List.of(hit),
                                                                                                                  1));
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/search/cached?q=budget").with(testSimpleUser()));
    response.andExpect(status().isOk())
            .andExpect(jsonPath("$.totalMatches").value(1))
            .andExpect(jsonPath("$.results[0].subject").value("Quarterly budget"))
            .andExpect(jsonPath("$.results[0].starred").value(true));

    // The Favorites filter has to reach the service, not just the query string.
    when(emailBoxService.searchCachedEmails(SIMPLE_USER, "budget", true, 5)).thenReturn(new EmailSearchResultPage(List.of(),
                                                                                                                 0));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/search/cached?q=budget&favorites=true").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailBoxService).searchCachedEmails(SIMPLE_USER, "budget", true, 5);

    // No mailbox connected: an empty section, not a 403.
    doThrow(IllegalAccessException.class).when(emailBoxService).searchCachedEmails(anyString(), anyString(), anyBoolean(), anyInt());
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/search/cached?q=budget").with(testSimpleUser()));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.totalMatches").value(0)).andExpect(jsonPath("$.results").isEmpty());

    // A blank query is the service's own message code, surfaced as a 400.
    doThrow(new IllegalArgumentException("emailConnector.search.criteriaRequired")).when(emailBoxService)
                                                                                  .searchCachedEmails(anyString(),
                                                                                                      anyString(),
                                                                                                      anyBoolean(),
                                                                                                      anyInt());
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/search/cached?q=%20").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());
  }

  @Test
  void getEmailCategories() throws Exception {
    when(emailBoxService.getEmailCategories(anyString(), any())).thenReturn(List.of(new EmailCategory(11L, "Important")));
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/categories").with(testSimpleUser()));
    response.andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(11))
            .andExpect(jsonPath("$[0].name").value("Important"));

    doThrow(IllegalAccessException.class).when(emailBoxService).getEmailCategories(anyString(), any());
    response = mockMvc.perform(get(EMAIL_BOX_PATH + "/categories").with(testSimpleUser()));
    response.andExpect(status().isForbidden());
  }

  @Test
  void getAvailableEmailCategories() throws Exception {
    when(emailBoxService.getAvailableEmailCategories(anyString(),
                                                     any())).thenReturn(List.of(new EmailCategory(11L, "Important")));
    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/categories/available").with(testSimpleUser()));
    response.andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(11));
  }

  @Test
  void linkEmailsToCategory() throws Exception {
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());

    when(emailBoxService.linkEmailsToCategory(anyList(), anyLong(), anyString(), anyString())).thenReturn(2);
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser())
                                                                     .content(asJsonString(List.of(123L, 456L)))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.linked").value(2));
    // No folder: the UIDs are the inbox's, as they always were.
    verify(emailBoxService).linkEmailsToCategory(List.of(123L, 456L), 11L, SIMPLE_USER, "INBOX");

    // Unknown category: the service's message code is surfaced as a 400, not a 500.
    doThrow(new IllegalArgumentException("emailConnector.category.notFound")).when(emailBoxService)
                                                                             .linkEmailsToCategory(anyList(),
                                                                                                   anyLong(),
                                                                                                   anyString(),
                                                                                                   anyString());
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser())
                                                                     .content(asJsonString(List.of(123L)))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isBadRequest());

    doThrow(IllegalAccessException.class).when(emailBoxService)
                                         .linkEmailsToCategory(anyList(), anyLong(), anyString(), anyString());
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser())
                                                                     .content(asJsonString(List.of(123L)))
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isForbidden());
  }

  /**
   * EXO-90421 -- a mail dragged onto a category from another folder than the inbox: its
   * UIDs reach the service with the folder they are numbered in, and a folder the
   * service refuses is a 400 carrying its message code.
   */
  @Test
  void linkEmailsToCategoryInAFolder() throws Exception {
    when(emailBoxService.linkEmailsToCategory(anyList(), anyLong(), anyString(), anyString())).thenReturn(1);
    ResultActions response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11?folder=CUSTOM:3").with(testSimpleUser())
                                                                                                    .content(asJsonString(List.of(5L)))
                                                                                                    .contentType(MediaType.APPLICATION_JSON)
                                                                                                    .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.linked").value(1));
    verify(emailBoxService).linkEmailsToCategory(List.of(5L), 11L, SIMPLE_USER, "CUSTOM:3");

    doThrow(new IllegalArgumentException("emailConnector.folder.notBrowsable")).when(emailBoxService)
                                                                               .linkEmailsToCategory(anyList(),
                                                                                                     anyLong(),
                                                                                                     anyString(),
                                                                                                     eq("ALL_MAIL"));
    response = mockMvc.perform(post(EMAIL_BOX_PATH + "/categories/11?folder=ALL_MAIL").with(testSimpleUser())
                                                                                     .content(asJsonString(List.of(5L)))
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("emailConnector.folder.notBrowsable"));
  }

  @Test
  void unlinkEmailsFromCategory() throws Exception {
    ResultActions response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser()));
    response.andExpect(status().isBadRequest());

    when(emailBoxService.unlinkEmailsFromCategory(anyList(), anyLong(), anyString(), anyString())).thenReturn(1);
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser())
                                                                       .content(asJsonString(List.of(123L)))
                                                                       .contentType(MediaType.APPLICATION_JSON)
                                                                       .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.unlinked").value(1));
    verify(emailBoxService).unlinkEmailsFromCategory(List.of(123L), 11L, SIMPLE_USER, "INBOX");

    doThrow(IllegalAccessException.class).when(emailBoxService)
                                         .unlinkEmailsFromCategory(anyList(), anyLong(), anyString(), anyString());
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/categories/11").with(testSimpleUser())
                                                                       .content(asJsonString(List.of(123L)))
                                                                       .contentType(MediaType.APPLICATION_JSON)
                                                                       .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isForbidden());
  }

  /**
   * EXO-90421 -- a category taken off a mail of another folder than the inbox: its UIDs
   * reach the service with that folder, and a folder the service refuses is a 400.
   */
  @Test
  void unlinkEmailsFromCategoryInAFolder() throws Exception {
    when(emailBoxService.unlinkEmailsFromCategory(anyList(), anyLong(), anyString(), anyString())).thenReturn(1);
    ResultActions response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/categories/11?folder=ARCHIVE").with(testSimpleUser())
                                                                                                     .content(asJsonString(List.of(5L)))
                                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                                     .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isOk()).andExpect(jsonPath("$.unlinked").value(1));
    verify(emailBoxService).unlinkEmailsFromCategory(List.of(5L), 11L, SIMPLE_USER, "ARCHIVE");

    doThrow(new IllegalArgumentException("emailConnector.folder.notBrowsable")).when(emailBoxService)
                                                                               .unlinkEmailsFromCategory(anyList(),
                                                                                                         anyLong(),
                                                                                                         anyString(),
                                                                                                         eq("ALL_MAIL"));
    response = mockMvc.perform(delete(EMAIL_BOX_PATH + "/categories/11?folder=ALL_MAIL").with(testSimpleUser())
                                                                                       .content(asJsonString(List.of(5L)))
                                                                                       .contentType(MediaType.APPLICATION_JSON)
                                                                                       .accept(MediaType.APPLICATION_JSON));
    response.andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("emailConnector.folder.notBrowsable"));
  }


  /**
   * The forward's own address under a draft's attachments: it answers the draft plus the
   * files that were left behind, and it is NOT the upload endpoint one segment up.
   * <p>
   * That last part is worth an assertion rather than a reading of the annotations. A
   * literal segment sitting where {@code POST /drafts/{id}/attachments} already lives is
   * exactly the shape that resolves to the wrong handler when something changes, and the
   * wrong handler here would read the query string as an upload and answer 400 on a
   * forward that is perfectly valid.
   *
   * @throws Exception when the mocked plumbing misbehaves
   */
  @Test
  void addForwardedAttachments() throws Exception {
    String path = EMAIL_BOX_PATH + "/drafts/draft-1/attachments/forwarded";
    // No message named at all: the caller has to say what is being forwarded.
    mockMvc.perform(post(path).with(testSimpleUser())).andExpect(status().isBadRequest());
    // Named, but the user has no draft under that id or no such message in that folder.
    mockMvc.perform(post(path + "?mailRemoteId=1212&folder=INBOX").with(testSimpleUser())).andExpect(status().isNotFound());

    when(emailBoxService.addForwardedAttachments(anyString(), anyString(), anyLong(),
                                                 any())).thenReturn(new ForwardedAttachments(new Email(),
                                                                                             List.of("too-big.zip")));
    ResultActions response = mockMvc.perform(post(path + "?mailRemoteId=1212&folder=INBOX").with(testSimpleUser()));

    response.andExpect(status().isOk());
    org.junit.jupiter.api.Assertions.assertTrue(response.andReturn().getResponse().getContentAsString().contains("too-big.zip"),
                                                "the sender is told which file the forward will not carry");
    verify(emailBoxService, never()).addDraftAttachment(anyString(), anyString(), any());
  }

  /**
   * A conversation nobody has summarised answers 404, not 200 with nothing in it.
   * <p>
   * This is the answer EVERY conversation gives on a deployment with no producer
   * installed, which is most of them, so it is the normal path rather than an error one
   * — and 404 is what lets the client tell "there is none" from "there is one and it is
   * empty" without inspecting a body.
   *
   * @throws Exception when the mocked plumbing misbehaves
   */
  @Test
  void getThreadAiSummaryWithoutOneAnswersNotFound() throws Exception {
    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1/ai-summary").with(testSimpleUser()))
           .andExpect(status().isNotFound());
  }

  /**
   * A stored summary comes back with its words and its staleness — the two things a
   * reader has to render, and the only two it is given.
   *
   * @throws Exception when the mocked plumbing misbehaves
   */
  @Test
  void getThreadAiSummaryAnswersTheSummaryAndItsStaleness() throws Exception {
    when(emailBoxService.getThreadAiSummary("thread-1",
                                            SIMPLE_USER)).thenReturn(new ThreadAiSummary("They agreed on Thursday.",
                                                                                         true,
                                                                                         new java.util.Date()));

    ResultActions response = mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1/ai-summary").with(testSimpleUser()));

    response.andExpect(status().isOk());
    String body = response.andReturn().getResponse().getContentAsString();
    org.junit.jupiter.api.Assertions.assertTrue(body.contains("They agreed on Thursday."));
    org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"stale\":true"),
                                                "a reader has to be able to say the summary is behind the conversation");
  }

  /**
   * Asking for one is accepted, not fulfilled: 202 and not 200, because nothing on this
   * side can promise a summary will be written at all.
   *
   * @throws Exception when the mocked plumbing misbehaves
   */
  @Test
  void refreshThreadAiSummaryIsAcceptedRatherThanFulfilled() throws Exception {
    mockMvc.perform(post(EMAIL_BOX_PATH + "/thread/thread-1/ai-summary/refresh").with(testSimpleUser()))
           .andExpect(status().isAccepted());

    verify(emailBoxService).requestThreadAiSummary("thread-1", SIMPLE_USER);
  }

  /**
   * A mailbox the user may not read answers neither its summaries nor requests for
   * them, and answers the same 403 the conversation read itself answers.
   *
   * @throws Exception when the mocked plumbing misbehaves
   */
  @Test
  void anUnreadableMailboxAnswersForbiddenOnBothSummaryEndpoints() throws Exception {
    when(emailBoxService.getThreadAiSummary(anyString(), anyString())).thenThrow(new IllegalAccessException());
    doThrow(new IllegalAccessException()).when(emailBoxService).requestThreadAiSummary(anyString(), anyString());

    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/thread-1/ai-summary").with(testSimpleUser()))
           .andExpect(status().isForbidden());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/thread/thread-1/ai-summary/refresh").with(testSimpleUser()))
           .andExpect(status().isForbidden());
  }

  private RequestPostProcessor testSimpleUser() {
    return user(SIMPLE_USER).password(TEST_PASSWORD).authorities(new SimpleGrantedAuthority("users"));
  }

  @SneakyThrows
  private String asJsonString(final Object obj) {
    return OBJECT_MAPPER.writeValueAsString(obj);
  }

  /**
   * The folder list is one GET, refresh included: the walk the user asks for reaches
   * the service as the flag, and the default is no walk.
   */
  @Test
  void getFolders() throws Exception {
    mockMvc.perform(get(EMAIL_BOX_PATH + "/folders").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getFolders(SIMPLE_USER, false);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/folders").param("refresh", "true").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).getFolders(SIMPLE_USER, true);
  }

  /**
   * The opt-in is a PATCH on the folder's id, and the cap's refusal reaches the client
   * as a 400 carrying the message code the screen shows -- in the BODY, under
   * {@code message}, where the Folders drawer reads it (EXO-90849).
   */
  @Test
  void setFolderSync() throws Exception {
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/5").param("sync", "true").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailBoxService).setCustomFolderSync(SIMPLE_USER, 5L, true);
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/5").param("sync", "false").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailBoxService).setCustomFolderSync(SIMPLE_USER, 5L, false);
    doThrow(new IllegalArgumentException("emailConnector.folder.tooMany")).when(emailBoxService)
                                                                          .setCustomFolderSync(SIMPLE_USER, 6L, true);
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/6").param("sync", "true").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.status").value(400))
           .andExpect(jsonPath("$.message").value("emailConnector.folder.tooMany"));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/5").with(testSimpleUser())).andExpect(status().isBadRequest());
  }

  /**
   * The on-demand refresh of one folder is its own POST, and a folder that is not
   * mirrored is a 400 rather than a silent no-op.
   */
  @Test
  void synchronizeFolder() throws Exception {
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders/5/synchronization").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).synchronizeCustomFolder(SIMPLE_USER, 5L);
    doThrow(new IllegalArgumentException("emailConnector.folder.notMirrored")).when(emailBoxService)
                                                                              .synchronizeCustomFolder(SIMPLE_USER, 7L);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders/7/synchronization").with(testSimpleUser()))
           .andExpect(status().isBadRequest());
  }

  /**
   * "Move to..." is folder-addressed exactly as the delete is, names its target, and
   * reaches its own service method -- never the archive, never the delete.
   */
  @Test
  void moveEmails() throws Exception {
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move").param("target", "CUSTOM:5").with(testSimpleUser()))
           .andExpect(status().isBadRequest());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move").param("target", "CUSTOM:5")
                                                  .with(testSimpleUser())
                                                  .content(asJsonString(new ArrayList<Long>()))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isNotFound());
    List<Long> emailIds = List.of(123L, 456L);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move").param("target", "CUSTOM:5")
                                                  .with(testSimpleUser())
                                                  .content(asJsonString(emailIds))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).moveToFolder(emailIds, SIMPLE_USER, MailFolder.INBOX, "CUSTOM:5");
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move").param("target", "CUSTOM:5")
                                                  .param("folder", MailFolder.SENT)
                                                  .with(testSimpleUser())
                                                  .content(asJsonString(emailIds))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).moveToFolder(emailIds, SIMPLE_USER, MailFolder.SENT, "CUSTOM:5");
    verify(emailBoxService, never()).archiveEmail(anyList(), anyString(), anyString());
    verify(emailBoxService, never()).deleteEmail(anyList(), anyString(), anyString());
    doThrow(new IllegalArgumentException("emailConnector.folder.unknown")).when(emailBoxService)
                                                                          .moveToFolder(emailIds, SIMPLE_USER, MailFolder.INBOX, "CUSTOM:99");
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move").param("target", "CUSTOM:99")
                                                  .with(testSimpleUser())
                                                  .content(asJsonString(emailIds))
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.unknown"));
  }

  /**
   * Every folder endpoint's 400 carries its folder code in the body, where the Folders
   * drawer and the folder name drawer read it (EXO-90849): create and rename with the
   * name codes, delete with {@code notEmpty}, the on-demand refresh with
   * {@code notMirrored}.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void everyFolderEndpointAnswersItsCodeInTheBody() throws Exception {
    when(emailBoxService.createCustomFolder(SIMPLE_USER, "Inbox", null)).thenThrow(new IllegalArgumentException("emailConnector.folder.name.reserved"));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders").param("name", "Inbox").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.name.reserved"));

    when(emailBoxService.renameCustomFolder(SIMPLE_USER, 5L, "Taken")).thenThrow(new IllegalArgumentException("emailConnector.folder.name.duplicate"));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/5/name").param("name", "Taken").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.name.duplicate"));

    doThrow(new IllegalArgumentException("emailConnector.folder.notEmpty")).when(emailBoxService).deleteCustomFolder(SIMPLE_USER, 5L, false);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/folders/5").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.notEmpty"));

    doThrow(new IllegalArgumentException("emailConnector.folder.notMirrored")).when(emailBoxService)
                                                                              .synchronizeCustomFolder(SIMPLE_USER, 7L);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders/7/synchronization").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.notMirrored"));
  }

  /**
   * Only a folder code is written into a body. A folder endpoint's 403, a 400 whose
   * reason is not a folder code, and another endpoint's 500 carrying an engine's text
   * all go on to Spring's own resolver untouched: the reason is the status line's, and
   * nothing is written into the body -- which on the platform's error page means no
   * {@code message} either (EXO-90849).
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void anyOtherRefusalKeepsItsReasonOutOfTheBody() throws Exception {
    when(emailBoxService.setCustomFolderSync(SIMPLE_USER, 8L, true)).thenThrow(new IllegalAccessException("refused"));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/8").param("sync", "true").with(testSimpleUser()))
           .andExpect(status().isForbidden())
           .andExpect(content().string(""));

    when(emailBoxService.setCustomFolderSync(SIMPLE_USER, 9L, true)).thenThrow(new IllegalArgumentException("For input string: \"x\""));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/9").param("sync", "true").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason("For input string: \"x\""))
           .andExpect(content().string(""));

    when(emailBoxService.renameCustomFolder(SIMPLE_USER, 8L, "Projects")).thenThrow(new MailboxRightMissingException(MailboxRights.DELETE_MAILBOX));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/8/name").param("name", "Projects").with(testSimpleUser()))
           .andExpect(status().isForbidden())
           .andExpect(status().reason(MailboxRightMissingException.CODE_PREFIX + MailboxRights.DELETE_MAILBOX))
           .andExpect(content().string(""));

    doThrow(new IllegalStateException("A1 NO [ALERT] /var/mail/simple locked")).when(emailBoxService).synchronize(SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/synchronization").with(testSimpleUser()))
           .andExpect(status().isInternalServerError())
           .andExpect(content().string(""));
  }

  /**
   * The status half of the guard: a folder code is written into a body on a 400 only.
   * No service raises a folder code as anything but an {@code IllegalArgumentException}
   * today, so this 500 is constructed rather than observed: it pins that a reason which
   * merely looks like a folder code, on another status, still never reaches a body.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void aFolderCodeOnAnotherStatusStaysOutOfTheBody() throws Exception {
    doThrow(new IllegalStateException("emailConnector.folder.notBrowsable")).when(emailBoxService).synchronize(SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/synchronization").with(testSimpleUser()))
           .andExpect(status().isInternalServerError())
           .andExpect(content().string(""));
  }

  /**
   * The undo of a move is its own endpoint, addressed by Message-ID, and reaches its
   * own service method with the two folders the way the client names them: the one the
   * messages are in now, and the one they go back to (the inbox when unsaid).
   */
  @Test
  void undoMoveEmails() throws Exception {
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:5").with(testSimpleUser()))
           .andExpect(status().isBadRequest());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:5")
                                                       .with(testSimpleUser())
                                                       .content(asJsonString(new ArrayList<String>()))
                                                       .contentType(MediaType.APPLICATION_JSON)
                                                       .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isNotFound());
    List<String> mailHeaderIds = List.of("<a@host>", "<b@host>");
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:5")
                                                       .with(testSimpleUser())
                                                       .content(asJsonString(mailHeaderIds))
                                                       .contentType(MediaType.APPLICATION_JSON)
                                                       .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).undoMove(mailHeaderIds, SIMPLE_USER, "CUSTOM:5", MailFolder.INBOX);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:5")
                                                       .param("target", MailFolder.SENT)
                                                       .with(testSimpleUser())
                                                       .content(asJsonString(mailHeaderIds))
                                                       .contentType(MediaType.APPLICATION_JSON)
                                                       .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    verify(emailBoxService).undoMove(mailHeaderIds, SIMPLE_USER, "CUSTOM:5", MailFolder.SENT);
    verify(emailBoxService, never()).moveToFolder(anyList(), anyString(), anyString(), anyString());
    doThrow(new IllegalArgumentException("emailConnector.folder.notMirrored")).when(emailBoxService)
                                                                              .undoMove(mailHeaderIds, SIMPLE_USER, "CUSTOM:99", MailFolder.INBOX);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:99")
                                                       .with(testSimpleUser())
                                                       .content(asJsonString(mailHeaderIds))
                                                       .contentType(MediaType.APPLICATION_JSON)
                                                       .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.notMirrored"));
    doThrow(new IllegalAccessException("not yours")).when(emailBoxService)
                                                    .undoMove(mailHeaderIds, SIMPLE_USER, "CUSTOM:7", MailFolder.INBOX);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:7")
                                                       .with(testSimpleUser())
                                                       .content(asJsonString(mailHeaderIds))
                                                       .contentType(MediaType.APPLICATION_JSON)
                                                       .accept(MediaType.APPLICATION_JSON))
           .andExpect(status().isForbidden());
  }

  // ---------------------------------------------------------------------------------
  // Scheduled send (EXO-90434)
  // ---------------------------------------------------------------------------------

  /**
   * Scheduling answers the scheduled mail, for the caller only: the owner is the
   * request's remote user, and the draft is the one the path names, whatever the body
   * claims.
   *
   * @throws Exception if the request fails
   */
  @Test
  void schedulingADraftIsTheCallersAndNamedByThePath() throws Exception {
    ScheduledEmail scheduled = new ScheduledEmail();
    scheduled.setDraftLocalId("draft-1");
    scheduled.setStatus(ScheduledSendStatus.SCHEDULED);
    when(emailScheduledSendService.schedule(any(Email.class), eq(1_900_000_000_000L), eq("Europe/Paris"), eq(SIMPLE_USER)))
                                                                                                                            .thenReturn(scheduled);
    Email draft = new Email();
    draft.setDraftLocalId("another-draft");
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .content(asJsonString(new ScheduleRequest(draft,
                                                                                                               1_900_000_000_000L,
                                                                                                               "Europe/Paris"))))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.draftLocalId").value("draft-1"))
           .andExpect(jsonPath("$.status").value("SCHEDULED"));
    ArgumentCaptor<Email> scheduledDraft = ArgumentCaptor.forClass(Email.class);
    verify(emailScheduledSendService).schedule(scheduledDraft.capture(), eq(1_900_000_000_000L), eq("Europe/Paris"), eq(SIMPLE_USER));
    assertEquals("draft-1", scheduledDraft.getValue().getDraftLocalId(), "the path names the draft");
  }

  /**
   * A send with an Undo (EXO-90837) is the caller's, for the draft the path names, and
   * answers when it goes; each refusal has its status, the Undo turned off included.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aSendWithAnUndoIsTheCallersAndAnswersEachRefusalItsStatus() throws Exception {
    when(emailScheduledSendService.sendUndoable(any(Email.class), eq(SIMPLE_USER))).thenReturn(new UndoableSend("draft-1",
                                                                                                                1_900_000_000_000L,
                                                                                                                10));
    Email draft = new Email();
    draft.setDraftLocalId("another-draft");
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send-undoable").with(testSimpleUser())
                                                                          .contentType(MediaType.APPLICATION_JSON)
                                                                          .content(asJsonString(draft)))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.draftLocalId").value("draft-1"))
           .andExpect(jsonPath("$.sendDate").value(1_900_000_000_000L))
           .andExpect(jsonPath("$.delaySeconds").value(10));
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailScheduledSendService).sendUndoable(sent.capture(), eq(SIMPLE_USER));
    assertEquals("draft-1", sent.getValue().getDraftLocalId(), "the path names the draft");

    Object[][] cases = { { new IllegalArgumentException(EmailScheduledSendService.UNDO_SEND_OFF), 400 },
        { new IllegalAccessException("no"), 403 }, { new SendModeMissingException(SendMode.AS), 403 },
        { new ObjectNotFoundException("gone"), 404 },
        { new ScheduledSendConflictException(ScheduledSendConflictException.LOCKED), 409 },
        { new DelegationRevokedException(DelegationRevokedException.REVOKED), 410 },
        { new IllegalStateException("emailConnector.scheduled.serverCopyRemains"), 500 } };
    for (Object[] testCase : cases) {
      doThrow((Exception) testCase[0]).when(emailScheduledSendService).sendUndoable(any(Email.class), anyString());
      mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send-undoable").with(testSimpleUser())
                                                                            .contentType(MediaType.APPLICATION_JSON)
                                                                            .content(asJsonString(new Email())))
             .andExpect(status().is((int) testCase[1]));
    }
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send-undoable").with(testSimpleUser())
                                                                          .contentType(MediaType.APPLICATION_JSON)
                                                                          .content(asJsonString(new Email())))
           .andExpect(status().is(500))
           .andExpect(status().reason("emailConnector.scheduled.serverCopyRemains"));
  }

  /**
   * The Undo (EXO-90837) is the caller's: it answers the draft taken back, 404 for a
   * mail the caller holds no such draft under, 409 with the code once the mail is on its
   * way or may have gone, 403 for a mailbox the caller may not use.
   *
   * @throws Exception if a request fails
   */
  @Test
  void anUndoAnswersTheDraftOrWhyNot() throws Exception {
    Email draft = new Email();
    draft.setDraftLocalId("draft-1");
    draft.setSubject("See you tomorrow");
    when(emailScheduledSendService.undoSend("draft-1", SIMPLE_USER)).thenReturn(draft);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/undo-send").with(testSimpleUser()))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.draftLocalId").value("draft-1"))
           .andExpect(jsonPath("$.subject").value("See you tomorrow"));

    Object[][] cases = { { new IllegalAccessException("no"), 403, null }, { new ObjectNotFoundException("draft-1"), 404, null },
        { new ScheduledSendConflictException(ScheduledSendConflictException.SENDING), 409, ScheduledSendConflictException.SENDING },
        { new ScheduledSendConflictException(EmailScheduledSendService.UNCERTAIN_CONFLICT), 409,
            EmailScheduledSendService.UNCERTAIN_CONFLICT } };
    for (Object[] testCase : cases) {
      doThrow((Exception) testCase[0]).when(emailScheduledSendService).undoSend(anyString(), anyString());
      ResultActions result = mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/undo-send").with(testSimpleUser()))
                                    .andExpect(status().is((int) testCase[1]));
      if (testCase[2] != null) {
        result.andExpect(status().reason((String) testCase[2]));
      }
    }
  }

  /**
   * Each refusal of a scheduling has its status: 400 with the code for a bad request,
   * 403 for a mailbox the caller may not use, 404 for a draft they do not have, 409 for
   * one already scheduled or being sent, 500 for a server copy that would not go.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aRefusedSchedulingAnswersItsStatus() throws Exception {
    String body = asJsonString(new ScheduleRequest(new Email(), 1_900_000_000_000L, "UTC"));
    Object[][] cases = { { new IllegalArgumentException("emailConnector.scheduled.date.tooSoon"), 400 },
        { new IllegalAccessException("no"), 403 }, { new ObjectNotFoundException("gone"), 404 },
        { new ScheduledSendConflictException(ScheduledSendConflictException.LOCKED), 409 },
        { new IllegalStateException("emailConnector.scheduled.serverCopyRemains"), 500 } };
    for (Object[] testCase : cases) {
      doThrow((Exception) testCase[0]).when(emailScheduledSendService).schedule(any(Email.class), anyLong(), anyString(), anyString());
      mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                       .contentType(MediaType.APPLICATION_JSON)
                                                                       .content(body))
             .andExpect(status().is((int) testCase[1]));
    }
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .content(asJsonString(new ScheduleRequest(new Email(), null, "UTC"))))
           .andExpect(status().isBadRequest());
  }

  /**
   * EXO-90584 -- a scheduling, or an edit of a scheduled mail, in the shared mailbox
   * owner's name that her consent does not cover answers 403 WITH the code naming the
   * shape, so the composer can say why and fall back to the caller's own name; a name
   * that cannot be used answers 400 with its code; an edit whose mailbox is no longer
   * shared answers 410.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aSchedulingInANameTheConsentDoesNotCoverAnswersItsCode() throws Exception {
    String body = asJsonString(new ScheduleRequest(new Email(), 1_900_000_000_000L, "UTC"));
    doThrow(new SendModeMissingException(SendMode.AS)).when(emailScheduledSendService)
                                                      .schedule(any(Email.class), anyLong(), anyString(), anyString());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .content(body))
           .andExpect(status().isForbidden())
           .andExpect(status().reason("emailConnector.sendMode.missing.AS"));
    doThrow(new SendModeUnavailableException(SendModeUnavailableException.REFUSED_BY_SERVER)).when(emailScheduledSendService)
                                                                                             .schedule(any(Email.class), anyLong(), anyString(), anyString());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .content(body))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason(SendModeUnavailableException.REFUSED_BY_SERVER));

    String edit = asJsonString(new ScheduleRequest(new Email(), null, null, List.of()));
    doThrow(new SendModeMissingException(SendMode.ON_BEHALF)).when(emailScheduledSendService)
                                                             .updateContent(anyString(), any(Email.class), any(), any(), any(), anyString());
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1/content").with(testSimpleUser())
                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                      .content(edit))
           .andExpect(status().isForbidden())
           .andExpect(status().reason("emailConnector.sendMode.missing.ON_BEHALF"));
    doThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED)).when(emailScheduledSendService)
                                                                               .updateContent(anyString(), any(Email.class), any(), any(), any(), anyString());
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1/content").with(testSimpleUser())
                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                      .content(edit))
           .andExpect(status().isGone());
  }

  /**
   * An update of a scheduled mail's content in place reaches the service as the caller,
   * with the draft, the files to take off and the optional date; each refusal answers
   * its status, and a request without a draft is a 400 (EXO-90434).
   *
   * @throws Exception if a request fails
   */
  @Test
  void anUpdateOfAScheduledMailsContentAnswersItsStatusForTheCallerOnly() throws Exception {
    Email draft = new Email();
    draft.setSubject("New subject");
    String body = asJsonString(new ScheduleRequest(draft, null, null, List.of(7L)));
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1/content").with(testSimpleUser())
                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                      .content(body))
           .andExpect(status().isOk());
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailScheduledSendService).updateContent(eq("draft-1"), sent.capture(), eq(List.of(7L)), isNull(), isNull(), eq(SIMPLE_USER));
    assertEquals("New subject", sent.getValue().getSubject());

    Object[][] cases = { { new IllegalArgumentException("emailConnector.scheduled.recipientsMandatory"), 400 },
        { new IllegalAccessException("no"), 403 }, { new ObjectNotFoundException("gone"), 404 },
        { new ScheduledSendConflictException(ScheduledSendConflictException.SENDING), 409 } };
    for (Object[] testCase : cases) {
      doThrow((Exception) testCase[0]).when(emailScheduledSendService)
                                      .updateContent(anyString(), any(Email.class), any(), any(), any(), anyString());
      mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1/content").with(testSimpleUser())
                                                                        .contentType(MediaType.APPLICATION_JSON)
                                                                        .content(body))
             .andExpect(status().is((int) testCase[1]));
    }
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1/content").with(testSimpleUser())
                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                      .content(asJsonString(new ScheduleRequest(null, null, null))))
           .andExpect(status().isBadRequest());
  }

  /**
   * Reschedule, cancel and send now answer 200/204, 404 for a mail the caller has not
   * scheduled and 409 for one being sent -- each for the caller only.
   *
   * @throws Exception if a request fails
   */
  @Test
  void theScheduledActionsAnswerTheirStatusForTheCallerOnly() throws Exception {
    String body = asJsonString(new ScheduleRequest(null, 1_900_000_000_000L, "UTC"));
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/draft-1").with(testSimpleUser())
                                                              .contentType(MediaType.APPLICATION_JSON)
                                                              .content(body))
           .andExpect(status().isOk());
    verify(emailScheduledSendService).reschedule("draft-1", 1_900_000_000_000L, "UTC", SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/scheduled/draft-1").with(testSimpleUser())).andExpect(status().isNoContent());
    verify(emailScheduledSendService).cancel("draft-1", SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/scheduled/draft-1/send").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailScheduledSendService).sendNow("draft-1", null, SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/scheduled/draft-1/send").param("readRevision", "4").with(testSimpleUser()))
           .andExpect(status().isOk());
    verify(emailScheduledSendService).sendNow("draft-1", 4L, SIMPLE_USER);

    doThrow(new ObjectNotFoundException("gone")).when(emailScheduledSendService).cancel("gone", SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/scheduled/gone").with(testSimpleUser())).andExpect(status().isNotFound());
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.SENDING)).when(emailScheduledSendService)
                                                                                        .sendNow("busy", null, SIMPLE_USER);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/scheduled/busy/send").with(testSimpleUser())).andExpect(status().isConflict());
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.SENDING)).when(emailScheduledSendService)
                                                                                        .cancel("busy", SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/scheduled/busy").with(testSimpleUser())).andExpect(status().isConflict());
    doThrow(new IllegalArgumentException("emailConnector.scheduled.date.tooFar")).when(emailScheduledSendService)
                                                                                 .reschedule("far", 1_900_000_000_000L, "UTC", SIMPLE_USER);
    mockMvc.perform(put(EMAIL_BOX_PATH + "/scheduled/far").with(testSimpleUser())
                                                          .contentType(MediaType.APPLICATION_JSON)
                                                          .content(body))
           .andExpect(status().isBadRequest());
  }

  /**
   * The list is the caller's, its page size bounded; the count is the caller's.
   *
   * @throws Exception if a request fails
   */
  @Test
  void theScheduledListAndCountAreTheCallers() throws Exception {
    mockMvc.perform(get(EMAIL_BOX_PATH + "/scheduled?offset=0&limit=500").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailScheduledSendService).getScheduledEmails(SIMPLE_USER, 0, 100);
    when(emailScheduledSendService.countScheduledEmails(SIMPLE_USER)).thenReturn(3L);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/scheduled/count").with(testSimpleUser()))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$").value(3));
  }

  /**
   * EXO-90595 -- the mailbox a draft belongs to reaches the composer as statuses: a first
   * save naming a share that is not the caller's answers 400 with its code (never the
   * "draft gone" 404), a schedule of a draft whose mailbox is no longer shared 410, a
   * send naming another mailbox than the draft's 400 with its code; and the draft's
   * mailbox reads 200 with its owner, or 204 for the caller's own.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aDraftsMailboxRefusalsAnswerTheirStatuses() throws Exception {
    doThrow(new IllegalArgumentException(EmailBoxService.MAILBOX_NOT_FOUND_CODE)).when(emailBoxService)
                                                                                 .saveDraft(any(Email.class), anyString(), anyBoolean());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts").with(testSimpleUser())
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(asJsonString(new Email())))
           .andExpect(status().isBadRequest())
           .andExpect(status().reason(EmailBoxService.MAILBOX_NOT_FOUND_CODE));
    when(emailBoxService.getDraftMailbox("draft-1", SIMPLE_USER)).thenReturn(new DraftMailbox(100L, "Anne", "anne@example.org", false));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/drafts/draft-1/mailbox").with(testSimpleUser()))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.delegationId").value(100))
           .andExpect(jsonPath("$.shared").value(false));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/drafts/draft-2/mailbox").with(testSimpleUser())).andExpect(status().isNoContent());
    doThrow(new DelegationRevokedException(DelegationRevokedException.REVOKED)).when(emailScheduledSendService)
                                                                               .schedule(any(Email.class), anyLong(), anyString(), anyString());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/schedule").with(testSimpleUser())
                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                     .content(asJsonString(new ScheduleRequest(new Email(), 1L, "UTC"))))
           .andExpect(status().isGone());
    Email draft = new Email();
    draft.setTo(List.of(new EmailRecipient("Bob", "bob@example.org", null, false)));
    doThrow(new IllegalArgumentException(EmailBoxService.MAILBOX_MISMATCH_CODE)).when(emailBoxService)
                                                                                .sendDraft(any(Email.class), anyString(), eq(101L), isNull());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send?delegationId=101").with(testSimpleUser())
                                                                                   .contentType(MediaType.APPLICATION_JSON)
                                                                                   .content(asJsonString(draft)))
           .andExpect(status().isBadRequest());
  }

  /**
   * EXO-98514 -- a save that was not written reaches the composer as such, with the draft
   * as it stands; one that was written says nothing of it, and a client cannot claim it. A
   * send made from an older text answers 409 with its code.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aDraftChangedElsewhereIsSaidToTheComposer() throws Exception {
    Email stands = new Email();
    stands.setDraftLocalId("draft-1");
    stands.setSubject("EVA's subject");
    when(emailBoxService.saveDraft(any(Email.class), anyString(), anyBoolean())).thenReturn(stands);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts").with(testSimpleUser())
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content("{\"draftLocalId\":\"draft-1\",\"changedElsewhere\":true}"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.changedElsewhere").doesNotHaveJsonPath());
    ArgumentCaptor<Email> read = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).saveDraft(read.capture(), anyString(), anyBoolean());
    assertNull(read.getValue().getChangedElsewhere());
    stands.setChangedElsewhere(true);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts").with(testSimpleUser())
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content("{\"draftLocalId\":\"draft-1\"}"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.changedElsewhere").value(true))
           .andExpect(jsonPath("$.subject").value("EVA's subject"));
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.CHANGED_ELSEWHERE)).when(emailBoxService)
                                                                                                 .sendDraft(any(Email.class), anyString(), isNull(), isNull());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts/draft-1/send").with(testSimpleUser())
                                                                 .contentType(MediaType.APPLICATION_JSON)
                                                                 .content("{\"to\":[{\"address\":\"bob@example.org\"}]}"))
           .andExpect(status().isConflict())
           .andExpect(status().reason("emailConnector.drafts.changedElsewhere"));
  }

  /**
   * EXO-98726 -- a text is kept with its files under the caller's name, the answer naming
   * the files left out; each refusal answers its status.
   *
   * @throws Exception if a request fails
   */
  @Test
  void keepAsNewDraft() throws Exception {
    String path = EMAIL_BOX_PATH + "/drafts/keep";
    String body = "{\"draft\":{\"draftLocalId\":\"new\"},\"sourceDraftLocalId\":\"old\",\"files\":[{\"id\":7,\"name\":\"a.pdf\"}]}";
    Email stored = new Email();
    stored.setDraftLocalId("new");
    List<KeptDraftFile> files = List.of(new KeptDraftFile(7L, null, "a.pdf", null));
    when(emailBoxService.keepAsNewDraft(any(Email.class), eq("old"), eq(files), eq(SIMPLE_USER), eq(true)))
                                                                                                          .thenReturn(new KeptDraft(stored,
                                                                                                                                    List.of("a.pdf"), Map.of("7", 8L)));
    mockMvc.perform(post(path + "?push=true").with(testSimpleUser()).contentType(MediaType.APPLICATION_JSON).content(body))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.draft.draftLocalId").value("new"))
           .andExpect(jsonPath("$.notKept[0]").value("a.pdf"))
           .andExpect(jsonPath("$.copies['7']").value(8));
    mockMvc.perform(post(path).with(testSimpleUser()).contentType(MediaType.APPLICATION_JSON).content("{}"))
           .andExpect(status().isBadRequest());
    Map<Exception, Integer> refusals = Map.of(new IllegalAccessException(), 403,
                                              new IllegalArgumentException(EmailBoxService.MAILBOX_NOT_FOUND_CODE), 400,
                                              new IllegalStateException("emailConnector.drafts.keep.fileNotStored"), 500);
    for (Map.Entry<Exception, Integer> refusal : refusals.entrySet()) {
      doThrow(refusal.getKey()).when(emailBoxService).keepAsNewDraft(any(), any(), any(), anyString(), eq(false));
      mockMvc.perform(post(path).with(testSimpleUser()).contentType(MediaType.APPLICATION_JSON).content(body))
             .andExpect(status().is(refusal.getValue()));
    }
    mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().is4xxClientError());
  }

  /**
   * A scheduled draft's lock reaches the composer as 409 on its save, and a draft being
   * sent refuses its discard with 409.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aScheduledDraftsLockAnswersConflict() throws Exception {
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.LOCKED)).when(emailBoxService)
                                                                                       .saveDraft(any(Email.class), anyString(), anyBoolean());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/drafts").with(testSimpleUser())
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(asJsonString(new Email())))
           .andExpect(status().isConflict());
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.SENDING)).when(emailBoxService)
                                                                                        .deleteDraft("draft-1", SIMPLE_USER);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/drafts/draft-1").with(testSimpleUser())).andExpect(status().isConflict());
  }

  /**
   * EXO-98514 -- a discard that names the revision its writer read is answered 409 with its
   * code when the draft was written since, and one that names none is a plain discard.
   *
   * @throws Exception if a request fails
   */
  @Test
  void aDiscardOfADraftChangedElsewhereAnswersConflict() throws Exception {
    doThrow(new ScheduledSendConflictException(ScheduledSendConflictException.CHANGED_ELSEWHERE)).when(emailBoxService)
                                                                                                 .deleteDraftAsRead("draft-1", SIMPLE_USER, 6L);
    when(emailBoxService.deleteDraftAsRead("draft-1", SIMPLE_USER, 7L)).thenReturn(true);
    when(emailBoxService.deleteDraft("draft-1", SIMPLE_USER)).thenReturn(true);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/drafts/draft-1?readRevision=6").with(testSimpleUser()))
           .andExpect(status().isConflict())
           .andExpect(status().reason("emailConnector.drafts.changedElsewhere"));
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/drafts/draft-1?readRevision=7").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService, never()).deleteDraft(anyString(), anyString());
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/drafts/draft-1").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).deleteDraft("draft-1", SIMPLE_USER);
  }

  /**
   * The answer to a read-receipt request reaches the service for the authenticated
   * caller -- never a user named in the request -- and each refusal gets its status:
   * 204 answered, 404 unknown or not the caller's, 400 not requested / not allowed /
   * no action, 409 already answered, 403 no usable connector, 500 not sent.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void answeringAReadReceiptRequestMapsEveryOutcome() throws Exception {
    String path = EMAIL_BOX_PATH + "/12/read-receipt";
    mockMvc.perform(post(path).with(testSimpleUser())
                              .content("{\"action\":\"SEND\"}")
                              .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isNoContent());
    verify(readReceiptService).respond(12L, SIMPLE_USER, ReadReceiptAction.SEND, false);
    mockMvc.perform(post(path).with(testSimpleUser())
                              .content("{\"action\":\"SEND\",\"automatic\":true}")
                              .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isNoContent());
    verify(readReceiptService).respond(12L, SIMPLE_USER, ReadReceiptAction.SEND, true);

    doThrow(new ObjectNotFoundException("gone")).when(readReceiptService).respond(12L, SIMPLE_USER, ReadReceiptAction.IGNORE, false);
    expectAnswer(path, "IGNORE").andExpect(status().isNotFound());

    doThrow(new IllegalArgumentException(ReadReceiptService.NOT_REQUESTED)).when(readReceiptService)
                                                                           .respond(13L, SIMPLE_USER, ReadReceiptAction.SEND, false);
    expectAnswer(EMAIL_BOX_PATH + "/13/read-receipt", "SEND").andExpect(status().isBadRequest());

    doThrow(new ReadReceiptConflictException(ReadReceiptConflictException.ALREADY_HANDLED)).when(readReceiptService)
                                                                                         .respond(14L, SIMPLE_USER, ReadReceiptAction.SEND, false);
    expectAnswer(EMAIL_BOX_PATH + "/14/read-receipt", "SEND").andExpect(status().isConflict());

    doThrow(IllegalAccessException.class).when(readReceiptService).respond(15L, SIMPLE_USER, ReadReceiptAction.SEND, false);
    expectAnswer(EMAIL_BOX_PATH + "/15/read-receipt", "SEND").andExpect(status().isForbidden());

    doThrow(new IllegalStateException(ReadReceiptService.SEND_FAILED)).when(readReceiptService)
                                                                     .respond(16L, SIMPLE_USER, ReadReceiptAction.SEND, false);
    expectAnswer(EMAIL_BOX_PATH + "/16/read-receipt", "SEND").andExpect(status().isInternalServerError());

    doThrow(new IllegalArgumentException(ReadReceiptService.INVALID_ACTION)).when(readReceiptService).respond(17L, SIMPLE_USER, null, false);
    mockMvc.perform(post(EMAIL_BOX_PATH + "/17/read-receipt").with(testSimpleUser())
                                                             .content("{}")
                                                             .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isBadRequest());
  }

  /**
   * Every read that feeds the reader is decorated with the prompt and the answer for the
   * caller; the JSON carries readReceiptRequested, readReceiptPrompt and
   * readReceiptAnswer, and never the one cached copy's readReceiptState; and a send's
   * payload brings readReceiptRequested in while a readReceiptTo, a readReceiptPrompt or
   * a readReceiptAnswer it may carry are ignored.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void theReaderIsToldWhatToDoAndThePayloadCannotAddressAReceipt() throws Exception {
    Email email = new Email();
    email.setId(12L);
    email.setReadReceiptRequested(true);
    email.setReadReceiptState(ReadReceiptState.SENT);
    when(emailBoxService.getOwnedEmailById(12L, SIMPLE_USER)).thenReturn(email);
    org.mockito.Mockito.doAnswer(invocation -> {
      ((Email) invocation.getArgument(0)).setReadReceiptPrompt(ReadReceiptPrompt.ASK);
      ((Email) invocation.getArgument(0)).setReadReceiptAnswer(ReadReceiptState.IGNORED);
      return null;
    }).when(readReceiptService).decorate(any(Email.class), eq(SIMPLE_USER));
    mockMvc.perform(get(EMAIL_BOX_PATH + "/favorites/12").with(testSimpleUser()))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.readReceiptRequested").value(true))
           .andExpect(jsonPath("$.readReceiptPrompt").value("ASK"))
           .andExpect(jsonPath("$.readReceiptAnswer").value("IGNORED"))
           .andExpect(jsonPath("$.readReceiptState").doesNotExist());

    when(emailBoxService.getEmailByMailRemoteIdAndUserId(34L, SIMPLE_USER, "INBOX", true, true, true, true)).thenReturn(email);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/34").with(testSimpleUser())).andExpect(status().isOk());
    verify(readReceiptService, org.mockito.Mockito.times(2)).decorate(any(Email.class), eq(SIMPLE_USER));
    List<Email> thread = List.of(email);
    when(emailBoxService.getThread("t", SIMPLE_USER, null)).thenReturn(thread);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/t").with(testSimpleUser())).andExpect(status().isOk());
    verify(readReceiptService).decorate(thread, SIMPLE_USER);
    when(emailBoxService.completeThread("t", SIMPLE_USER, null)).thenReturn(thread);
    mockMvc.perform(get(EMAIL_BOX_PATH + "/thread/t/complete").with(testSimpleUser())).andExpect(status().isOk());
    verify(readReceiptService, org.mockito.Mockito.times(2)).decorate(thread, SIMPLE_USER);

    mockMvc.perform(post(EMAIL_BOX_PATH + "/send").with(testSimpleUser())
                                                  .content("{\"to\":[{\"address\":\"bob@example.org\"}],\"readReceiptRequested\":true,"
                                                      + "\"readReceiptTo\":\"eve@tracker.example\",\"readReceiptPrompt\":\"AUTO\","
                                                      + "\"readReceiptAnswer\":\"SENT\"}")
                                                  .contentType(MediaType.APPLICATION_JSON))
           .andExpect(status().isOk());
    ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
    verify(emailBoxService).sendEmail(sent.capture(), eq(SIMPLE_USER), isNull(), isNull());
    org.junit.jupiter.api.Assertions.assertTrue(sent.getValue().isReadReceiptRequested());
    org.junit.jupiter.api.Assertions.assertNull(sent.getValue().getReadReceiptTo(), "read-only: never from a payload");
    org.junit.jupiter.api.Assertions.assertNull(sent.getValue().getReadReceiptPrompt());
    org.junit.jupiter.api.Assertions.assertNull(sent.getValue().getReadReceiptAnswer(),
                                                "read-only: an answer is never claimed by a payload");
  }

  /**
   * Every verb that can act in a shared mailbox answers its two delegation refusals the
   * same way: a right the share does not give is 403 with the missing right's code, a
   * share withdrawn meanwhile is 410 with its own (EXO-90499). The trash and junk
   * restores also answer a refusal of the request itself -- a move between two mailboxes
   * -- as 400 with its code.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void everySharedMailboxVerbAnswersTheDelegationRefusals() throws Exception {
    MailboxRightMissingException missing = new MailboxRightMissingException(MailboxRights.KEEP_SEEN);
    DelegationRevokedException revoked = new DelegationRevokedException(DelegationRevokedException.REVOKED);
    IllegalArgumentException crossMailbox = new IllegalArgumentException("emailConnector.folder.crossMailbox");
    String ids = "[1212]";

    when(emailBoxService.getEmailBox(anyString(), anyString(), anyBoolean())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> get(EMAIL_BOX_PATH).param("folder", "CUSTOM:8"));

    when(emailBoxService.setCustomFolderSync(anyString(), anyLong(), anyBoolean())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> patch(EMAIL_BOX_PATH + "/folders/8").param("sync", "true"));

    when(emailBoxService.renameCustomFolder(anyString(), anyLong(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> patch(EMAIL_BOX_PATH + "/folders/8/name").param("name", "Projects"));

    doThrow(missing).doThrow(revoked).when(emailBoxService).deleteCustomFolder(anyString(), anyLong(), anyBoolean());
    expectDelegationRefusals(() -> delete(EMAIL_BOX_PATH + "/folders/8"));

    when(emailBoxService.moveCustomFolder(anyString(), anyLong(), any(), any())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> patch(EMAIL_BOX_PATH + "/folders/8/parent").param("parentId", "9"));

    doThrow(missing).doThrow(revoked).when(emailBoxService).synchronizeCustomFolder(anyString(), anyLong());
    expectDelegationRefusals(() -> post(EMAIL_BOX_PATH + "/folders/8/synchronization"));

    when(emailBoxService.moveToFolder(anyList(), anyString(), anyString(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> post(EMAIL_BOX_PATH + "/move").param("folder", "CUSTOM:8")
                                                                  .param("target", "CUSTOM:9")
                                                                  .contentType(MediaType.APPLICATION_JSON)
                                                                  .content(ids));

    when(emailBoxService.undoMove(anyList(), anyString(), anyString(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> post(EMAIL_BOX_PATH + "/move/undo").param("folder", "CUSTOM:9")
                                                                       .contentType(MediaType.APPLICATION_JSON)
                                                                       .content("[\"<a@b>\"]"));

    when(emailBoxService.updateEmailReadStatus(anyList(), anyString(), anyString(), anyBoolean(), anyBoolean())).thenThrow(missing,
                                                                                                                            revoked);
    expectDelegationRefusals(() -> patch(EMAIL_BOX_PATH).param("readStatus", "true")
                                                        .param("folder", "CUSTOM:8")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(ids));

    when(emailBoxService.deleteEmail(anyList(), anyString(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> delete(EMAIL_BOX_PATH).param("folder", "CUSTOM:8")
                                                         .contentType(MediaType.APPLICATION_JSON)
                                                         .content(ids));

    when(emailBoxService.archiveEmail(anyList(), anyString(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> delete(EMAIL_BOX_PATH + "/archive").param("folder", "CUSTOM:8")
                                                                      .contentType(MediaType.APPLICATION_JSON)
                                                                      .content(ids));

    when(emailBoxService.purgeEmail(anyList(), anyString())).thenThrow(missing, revoked);
    expectDelegationRefusals(() -> delete(EMAIL_BOX_PATH + "/trash").contentType(MediaType.APPLICATION_JSON).content(ids));

    when(emailBoxService.markAsJunk(anyList(), anyString(), anyString())).thenThrow(missing, revoked, crossMailbox);
    expectDelegationRefusals(() -> post(EMAIL_BOX_PATH + "/junk").param("folder", "CUSTOM:8")
                                                                  .contentType(MediaType.APPLICATION_JSON)
                                                                  .content(ids));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/junk").param("folder", "CUSTOM:8")
                                                  .contentType(MediaType.APPLICATION_JSON)
                                                  .content(ids)
                                                  .with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value(crossMailbox.getMessage()));

    for (String restore : List.of(MailFolder.TRASH, MailFolder.JUNK)) {
      String path = EMAIL_BOX_PATH + (MailFolder.TRASH.equals(restore) ? "/trash/restore" : "/junk/restore");
      when(emailBoxService.restore(anyList(), anyString(), eq(restore))).thenThrow(missing, revoked, crossMailbox);
      expectDelegationRefusals(() -> post(path).contentType(MediaType.APPLICATION_JSON).content(ids));
      mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(ids).with(testSimpleUser()))
             .andExpect(status().isBadRequest())
             .andExpect(jsonPath("$.message").value(crossMailbox.getMessage()));
    }
  }

  /**
   * Sends a request twice, the service refusing it first for a missing right, then for
   * a withdrawn share.
   *
   * @param request builds the request; called once per send
   * @throws Exception when a request cannot be performed
   */
  private void expectDelegationRefusals(Supplier<MockHttpServletRequestBuilder> request) throws Exception {
    mockMvc.perform(request.get().with(testSimpleUser()))
           .andExpect(status().isForbidden())
           .andExpect(status().reason(MailboxRightMissingException.CODE_PREFIX + MailboxRights.KEEP_SEEN));
    mockMvc.perform(request.get().with(testSimpleUser()))
           .andExpect(status().isGone())
           .andExpect(status().reason(DelegationRevokedException.REVOKED));
  }

  /**
   * Posts an answer.
   *
   * @param path the path
   * @param action the action
   * @return the result
   * @throws Exception when the request cannot be performed
   */
  private ResultActions expectAnswer(String path, String action) throws Exception {
    return mockMvc.perform(post(path).with(testSimpleUser())
                                     .content("{\"action\":\"" + action + "\"}")
                                     .contentType(MediaType.APPLICATION_JSON));
  }

  /**
   * EXO-90839: a folder is created inside one of the caller's folders when a parent is
   * named, at the top level otherwise; a parent of a mailbox shared with the caller is
   * refused with 403, one that cannot hold a folder with 400 and its code.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void createFolderPassesTheParentAndAnswersItsRefusals() throws Exception {
    when(emailBoxService.createCustomFolder(SIMPLE_USER, "Acme", 4L)).thenReturn(new MailFolderView());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders").with(testSimpleUser()).param("name", "Acme").param("parentId", "4"))
           .andExpect(status().isOk());
    verify(emailBoxService).createCustomFolder(SIMPLE_USER, "Acme", 4L);

    when(emailBoxService.createCustomFolder(SIMPLE_USER, "Top", null)).thenReturn(new MailFolderView());
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders").with(testSimpleUser()).param("name", "Top")).andExpect(status().isOk());
    verify(emailBoxService).createCustomFolder(SIMPLE_USER, "Top", null);

    when(emailBoxService.createCustomFolder(SIMPLE_USER, "Acme", 8L)).thenThrow(new MailboxRightMissingException(MailboxRights.DELETE_MAILBOX));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders").with(testSimpleUser()).param("name", "Acme").param("parentId", "8"))
           .andExpect(status().isForbidden());

    when(emailBoxService.createCustomFolder(SIMPLE_USER, "Acme", 5L)).thenThrow(new IllegalArgumentException("emailConnector.folder.parent.invalid"));
    mockMvc.perform(post(EMAIL_BOX_PATH + "/folders").with(testSimpleUser()).param("name", "Acme").param("parentId", "5"))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.parent.invalid"));
  }

  /**
   * EXO-90839: a move names its parent, or none for the top level, and an optional new
   * name; a parent inside the folder is refused with 400 and its code.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void moveFolderPassesTheParentAndTheNameAndAnswersAnInvalidParent() throws Exception {
    when(emailBoxService.moveCustomFolder(SIMPLE_USER, 7L, 4L, "Renamed")).thenReturn(new MailFolderView());
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/7/parent").with(testSimpleUser())
                                                               .param("parentId", "4")
                                                               .param("name", "Renamed"))
           .andExpect(status().isOk());
    verify(emailBoxService).moveCustomFolder(SIMPLE_USER, 7L, 4L, "Renamed");

    when(emailBoxService.moveCustomFolder(SIMPLE_USER, 7L, null, null)).thenReturn(new MailFolderView());
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/7/parent").with(testSimpleUser())).andExpect(status().isOk());
    verify(emailBoxService).moveCustomFolder(SIMPLE_USER, 7L, null, null);

    when(emailBoxService.moveCustomFolder(SIMPLE_USER, 7L, 9L, null)).thenThrow(new IllegalArgumentException("emailConnector.folder.parent.invalid"));
    mockMvc.perform(patch(EMAIL_BOX_PATH + "/folders/7/parent").with(testSimpleUser()).param("parentId", "9"))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.parent.invalid"));
  }

  /**
   * EXO-90839: a delete takes the folders inside it only when the caller says so; the
   * default is not to, and a folder with sub-folders is then refused with its code.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void deleteFolderTakesItsSubFoldersOnlyWhenAsked() throws Exception {
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/folders/7").with(testSimpleUser()).param("subFolders", "true"))
           .andExpect(status().isOk());
    verify(emailBoxService).deleteCustomFolder(SIMPLE_USER, 7L, true);

    doThrow(new IllegalArgumentException("emailConnector.folder.hasSubFolders")).when(emailBoxService)
                                                                              .deleteCustomFolder(SIMPLE_USER, 8L, false);
    mockMvc.perform(delete(EMAIL_BOX_PATH + "/folders/8").with(testSimpleUser()))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.message").value("emailConnector.folder.hasSubFolders"));
  }
}
