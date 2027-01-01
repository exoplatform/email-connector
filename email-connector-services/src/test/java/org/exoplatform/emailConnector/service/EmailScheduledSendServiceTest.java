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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.notification.NotificationContext;
import org.exoplatform.commons.api.notification.command.NotificationCommand;
import org.exoplatform.commons.api.notification.command.NotificationExecutor;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.notification.impl.NotificationContextImpl;
import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.emailConnector.exception.ScheduledSendConflictException;
import org.exoplatform.emailConnector.exception.ScheduledSendFailure;
import org.exoplatform.emailConnector.model.DraftMailbox;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailOutgoingAttachment;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailScheduledSend;
import org.exoplatform.emailConnector.model.OwnerCopy;
import org.exoplatform.emailConnector.model.ScheduledEmail;
import org.exoplatform.emailConnector.model.ScheduledSendError;
import org.exoplatform.emailConnector.model.ScheduledSendStatus;
import org.exoplatform.emailConnector.model.UndoSendSettings;
import org.exoplatform.emailConnector.model.UndoableSend;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.notification.plugin.ScheduledEmailFailedNotificationPlugin;
import org.exoplatform.emailConnector.storage.EmailBoxStorage;
import org.exoplatform.emailConnector.storage.EmailScheduledSendStorage;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;

import io.meeds.common.ContainerTransactional;
import io.meeds.social.util.JsonUtils;

/**
 * The scheduled-send rules, against a mocked storage and a mocked mailbox service, with
 * the pool replaced by one that runs on the calling thread (see
 * {@code EmailSyncServiceTest} for why the container is stated through a mocked static
 * and why the work must then run on this thread).
 */
@ExtendWith(MockitoExtension.class)
public class EmailScheduledSendServiceTest {

  private static final String                         USER     = "alice";

  private static final String                         LOCAL_ID = "draft-1";

  // A whole second, as the service's clock always answers.
  private static final Date                           NOW      = new Date(1_800_000_000_000L);

  @Mock
  private EmailScheduledSendStorage                   storage;

  @Mock
  private EmailBoxService                             emailBoxService;

  @Mock
  private EmailBoxStorage                             emailBoxStorage;

  @Mock
  private UserEmailSettingService                     userEmailSettingService;

  @Mock
  private IdentityManager                             identityManager;

  @Mock
  private ExoContainer                                container;

  @Mock
  private EmailDelegationService                      emailDelegationService;

  @Mock
  private SettingService                              settingService;

  @Mock
  private ScheduledExecutorService                    heldTimer;

  @InjectMocks
  private EmailScheduledSendService                   service;

  private MockedStatic<ExoContainerContext>           containerContext;

  private MockedStatic<NotificationContextImpl>       notifications;

  private final List<NotificationContext>             notified = new ArrayList<>();

  /**
   * States a container, an inline pool, the database clock, an active owner, and a
   * notification pipeline that records instead of sending.
   */
  @BeforeEach
  void setUp() {
    containerContext = mockStatic(ExoContainerContext.class);
    containerContext.when(ExoContainerContext::getCurrentContainer).thenReturn(container);
    ReflectionTestUtils.setField(service, "executor", new InlineExecutor(2));
    ReflectionTestUtils.setField(service, "heldTimer", heldTimer);
    ReflectionTestUtils.setField(service, "recovered", true);
    ReflectionTestUtils.setField(EmailConnectorUtils.class, "syncNodeName", "node-a");
    lenient().when(storage.currentTimestamp()).thenReturn(new Date(System.currentTimeMillis()));
    Identity identity = new Identity(USER);
    identity.setEnable(true);
    lenient().when(identityManager.getOrCreateUserIdentity(USER)).thenReturn(identity);
    UserEmailSetting setting = new UserEmailSetting("1", "alice@example.org", null, null, null, 0, 0L, null, null, "c", true);
    lenient().when(userEmailSettingService.getUserEmailSetting(USER)).thenReturn(setting);
    lenient().when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(true);
    Email draft = new Email();
    draft.setSubject("See you tomorrow");
    draft.setMailHeaderId("<draft@example.org>");
    lenient().when(emailBoxStorage.getDraftByLocalId(USER, LOCAL_ID)).thenReturn(draft);
    notifications = mockStatic(NotificationContextImpl.class);
    notifications.when(NotificationContextImpl::cloneInstance).thenAnswer(invocation -> {
      NotificationContext ctx = mock(NotificationContext.class, org.mockito.Answers.RETURNS_SELF);
      NotificationExecutor executor = mock(NotificationExecutor.class, org.mockito.Answers.RETURNS_SELF);
      lenient().when(ctx.getNotificationExecutor()).thenReturn(executor);
      lenient().when(ctx.makeCommand(any())).thenReturn(mock(NotificationCommand.class));
      notified.add(ctx);
      return ctx;
    });
  }

  /**
   * Takes the stated statics away again.
   */
  @AfterEach
  void tearDown() {
    containerContext.close();
    notifications.close();
    ReflectionTestUtils.setField(EmailConnectorUtils.class, "syncNodeName", null);
  }

  /**
   * A user who may not use their mailbox is refused as such, before the input is
   * judged: access comes before validation (backend-spring.md §5), so a bad date from a
   * user with no mailbox is a 401, not a 400.
   */
  @Test
  void aScheduleFromAUserWithoutAMailboxIsRefusedBeforeItsDateIsJudged() {
    when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(false);
    long now = service.now().getTime();
    assertThrows(IllegalAccessException.class, () -> service.schedule(draft(), now + 30_000, "Mars/Olympus", USER));
    verifyNoInteractions(emailBoxService);
  }

  /**
   * A date is refused below the minimum delay and beyond the horizon, measured on the
   * clock; a zone must be a real one; a mail needs a recipient; nothing reaches the
   * mailbox service when any of them fails.
   *
   * @throws Exception never
   */
  @Test
  void aScheduleIsValidatedAgainstTheClockBeforeAnythingIsTouched() throws Exception {
    long now = service.now().getTime();
    assertRefused(EmailScheduledSendService.DATE_TOO_SOON, () -> service.schedule(draft(), now + 30_000, "UTC", USER));
    assertRefused(EmailScheduledSendService.DATE_TOO_FAR,
                  () -> service.schedule(draft(), now + 366L * 86_400_000L, "UTC", USER));
    assertRefused(EmailScheduledSendService.INVALID_TIME_ZONE, () -> service.schedule(draft(), now + 3_600_000, "Mars/Olympus", USER));
    assertRefused(EmailScheduledSendService.INVALID_TIME_ZONE, () -> service.schedule(draft(), now + 3_600_000, null, USER));
    Email noRecipient = draft();
    noRecipient.setTo(List.of());
    assertRefused(EmailScheduledSendService.RECIPIENTS_MANDATORY, () -> service.schedule(noRecipient, now + 3_600_000, "UTC", USER));
    verify(emailBoxService, never()).scheduleDraft(any(), anyString(), any());
  }

  /**
   * A valid schedule creates a SCHEDULED row due at the chosen instant, with its zone,
   * through the mailbox service's freezing of the draft; the per-user limit refuses the
   * one too many.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aValidScheduleCreatesARowDueAtTheChosenInstantWithinTheLimit() throws Exception {
    long at = service.now().getTime() + 3_600_000L;
    Email saved = draft();
    saved.setId(9L);
    saved.setDraftLocalId(LOCAL_ID);
    saved.setThreadId("thread-9");
    when(emailBoxService.scheduleDraft(any(Email.class), eq(USER), any())).thenAnswer(invocation -> {
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(2);
      return scheduler.apply(saved);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> invocation.getArgument(0));

    ScheduledEmail scheduled = service.schedule(draft(), at, "Europe/Paris", USER);

    ArgumentCaptor<EmailScheduledSend> row = ArgumentCaptor.forClass(EmailScheduledSend.class);
    verify(storage).create(row.capture());
    assertEquals(9L, row.getValue().getEmailId());
    assertEquals(ScheduledSendStatus.SCHEDULED, row.getValue().getStatus());
    assertEquals(at, row.getValue().getScheduledDate().getTime());
    assertEquals(at, row.getValue().getNextAttemptDate().getTime());
    assertEquals("Europe/Paris", scheduled.getTimeZone());
    assertEquals(LOCAL_ID, scheduled.getDraftLocalId());
    assertEquals("thread-9", scheduled.getThreadId());

    when(storage.countListed(USER)).thenReturn(100L);
    assertRefused(EmailScheduledSendService.LIMIT_REACHED, () -> service.schedule(draft(), at, "UTC", USER));
  }

  /**
   * A due mail is claimed and sent as its owner; the "sent" record lands under the run's
   * own claim; nothing is notified. A mail another node claimed first is not sent here.
   *
   * @throws Exception never
   */
  @Test
  void aDueMailIsClaimedSentAndRecordedUnderItsOwnClaim() throws Exception {
    EmailScheduledSend claimed = claimedRow(1);
    when(storage.findDueToSend(any(Date.class), eq(2))).thenReturn(List.of(31L, 32L));
    when(storage.claim(eq(31L), eq("node-a"), any(Date.class), eq(ScheduledSendStatus.SCHEDULED))).thenReturn(true);
    when(storage.claim(eq(32L), eq("node-a"), any(Date.class), eq(ScheduledSendStatus.SCHEDULED))).thenReturn(false);
    when(storage.get(31L)).thenReturn(claimed);
    doAnswer(invocation -> {
      ((Runnable) invocation.getArgument(2)).run();
      return null;
    }).when(emailBoxService).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    when(storage.markSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class))).thenReturn(true);

    assertEquals(1, service.dispatchDue());

    verify(emailBoxService, times(1)).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    verify(storage).markSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class));
    verify(storage, never()).get(32L);
    assertTrue(notified.isEmpty(), "a sent mail notifies nobody");
  }

  /**
   * An edit of a scheduled mail's content runs in the mailbox service's transaction and
   * takes the schedule row there, first: kept date, the row taken for the edit; a new
   * date, the row rescheduled in the same step; the new files' uploads released after.
   * The answer names the revision written (EXO-98514), also when another window cancels
   * the mail right after.
   *
   * @throws Exception never
   */
  @Test
  void anEditTakesTheRowInTheTransactionThenReleasesTheUploads() throws Exception {
    EmailScheduledSend row = claimedRow(0);
    row.setStatus(ScheduledSendStatus.SCHEDULED);
    when(storage.get(USER, LOCAL_ID)).thenReturn(row);
    when(storage.takeForEdit(eq(USER), eq(LOCAL_ID), any(Date.class))).thenReturn(true);
    Email written = draft();
    written.setDraftRevision(5L);
    doAnswer(invocation -> {
      ((EmailBoxService.ScheduleTaker) invocation.getArgument(3)).take();
      return written;
    }).when(emailBoxService).updateScheduledDraft(any(Email.class), any(), eq(USER), any(EmailBoxService.ScheduleTaker.class));
    Email edited = draft();
    edited.setAttachments(List.of(new EmailOutgoingAttachment("upload-1", "slides.pdf", "application/pdf", 10L)));

    assertEquals(5L, service.updateContent(LOCAL_ID, edited, List.of(7L), null, null, USER).getDraftRevision());

    verify(emailBoxService).updateScheduledDraft(eq(edited), eq(List.of(7L)), eq(USER), any(EmailBoxService.ScheduleTaker.class));
    verify(storage).takeForEdit(eq(USER), eq(LOCAL_ID), any(Date.class));
    verify(storage, never()).reschedule(anyString(), anyString(), any(Date.class), anyString(), any(Date.class));
    verify(emailBoxService).releaseUploads(List.of("upload-1"));

    long later = System.currentTimeMillis() + 3_600_000;
    when(storage.reschedule(eq(USER), eq(LOCAL_ID), any(Date.class), eq("UTC"), any(Date.class))).thenReturn(true);
    service.updateContent(LOCAL_ID, draft(), null, later, "UTC", USER);
    verify(storage).reschedule(eq(USER), eq(LOCAL_ID), eq(new Date(later)), eq("UTC"), any(Date.class));

    when(storage.get(USER, LOCAL_ID)).thenReturn(null);
    ScheduledEmail cancelledSince = service.updateContent(LOCAL_ID, draft(), null, null, null, USER);
    assertEquals(LOCAL_ID, cancelledSince.getDraftLocalId());
    assertEquals(5L, cancelledSince.getDraftRevision());
    assertNull(cancelledSince.getStatus());
  }

  /**
   * An edit of a mail being sent, sent or uncertain is refused from inside the
   * transaction, as a conflict, and the uploads are left alone; a bad request is
   * refused before any of it.
   */
  @Test
  void anEditOfAMailOnItsWayIsAConflictAndWritesNothing() throws Exception {
    EmailScheduledSend row = claimedRow(1);
    when(storage.get(USER, LOCAL_ID)).thenReturn(row);
    when(storage.takeForEdit(eq(USER), eq(LOCAL_ID), any(Date.class))).thenReturn(false);
    doAnswer(invocation -> {
      ((EmailBoxService.ScheduleTaker) invocation.getArgument(3)).take();
      return null;
    }).when(emailBoxService).updateScheduledDraft(any(Email.class), any(), eq(USER), any(EmailBoxService.ScheduleTaker.class));

    ScheduledSendConflictException conflict = assertThrows(ScheduledSendConflictException.class,
                                                           () -> service.updateContent(LOCAL_ID, draft(), null, null, null, USER));
    assertEquals(ScheduledSendConflictException.SENDING, conflict.getMessage());
    row.setStatus(ScheduledSendStatus.SENT);
    assertEquals(ScheduledSendConflictException.SENT,
                 assertThrows(ScheduledSendConflictException.class,
                              () -> service.updateContent(LOCAL_ID, draft(), null, null, null, USER)).getMessage());
    row.setStatus(ScheduledSendStatus.UNCERTAIN);
    assertEquals(EmailScheduledSendService.UNCERTAIN_CONFLICT,
                 assertThrows(ScheduledSendConflictException.class,
                              () -> service.updateContent(LOCAL_ID, draft(), null, null, null, USER)).getMessage());
    when(storage.get(USER, LOCAL_ID)).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> service.updateContent(LOCAL_ID, draft(), null, null, null, USER));
    verify(emailBoxService, never()).releaseUploads(any());

    Email noRecipient = draft();
    noRecipient.setTo(List.of());
    assertRefused(EmailScheduledSendService.RECIPIENTS_MANDATORY,
                  () -> service.updateContent(LOCAL_ID, noRecipient, null, null, null, USER));
    assertRefused(EmailScheduledSendService.DATE_TOO_SOON,
                  () -> service.updateContent(LOCAL_ID, draft(), null, System.currentTimeMillis() + 1000, "UTC", USER));
    verify(emailBoxService, times(4)).updateScheduledDraft(any(Email.class), any(), eq(USER), any(EmailBoxService.ScheduleTaker.class));
  }

  /**
   * A pool with no free thread asks the storage for nothing and ends the tick quietly
   * (a page of size zero is refused by Spring Data).
   */
  @Test
  void aFullPoolDispatchesNothingAndAsksForNothing() {
    InlineExecutor full = new InlineExecutor(2);
    full.active = 2;
    ReflectionTestUtils.setField(service, "executor", full);
    assertEquals(0, service.dispatchDue());
    verify(storage, never()).findDueToSend(any(Date.class), org.mockito.ArgumentMatchers.anyInt());
    verify(storage, never()).findDueToCheck(any(Date.class), org.mockito.ArgumentMatchers.anyInt());
  }

  /**
   * "Send now" is in flight before its claim: a first-tick recovery running meanwhile
   * excludes it.
   *
   * @throws Exception never
   */
  @Test
  void aSendNowIsInFlightBeforeItsClaim() throws Exception {
    EmailScheduledSend claimed = claimedRow(1);
    when(storage.get(USER, LOCAL_ID)).thenReturn(claimed);
    when(storage.claimNow(eq(USER), eq(LOCAL_ID), eq("node-a"), any(Date.class))).thenAnswer(invocation -> {
      assertTrue(((java.util.Set<?>) ReflectionTestUtils.getField(service, "inFlight")).contains(31L));
      return true;
    });
    service.sendNow(LOCAL_ID, null, USER);
    assertTrue(((java.util.Set<?>) ReflectionTestUtils.getField(service, "inFlight")).isEmpty());
  }

  /**
   * A failure to connect is retried after a back-off (+1, +5, +15 minutes), never
   * beyond the retry budget, where it becomes FAILED and the owner is told.
   *
   * @throws Exception never
   */
  @Test
  void aFailureToConnectIsRetriedWithABackOffThenFails() throws Exception {
    givenTheSendFails(ScheduledSendFailure.Kind.TRANSIENT, ScheduledSendError.NETWORK);
    long[] expectedMinutes = { 1, 5, 15 };
    for (int attempts = 1; attempts <= 3; attempts++) {
      EmailScheduledSend claimed = claimedRow(attempts);
      service.runClaimed(claimed);
      ArgumentCaptor<Date> next = ArgumentCaptor.forClass(Date.class);
      verify(storage).endRun(eq(31L),
                             eq("node-a"),
                             eq(NOW),
                             eq(ScheduledSendStatus.SCHEDULED),
                             eq(ScheduledSendError.NETWORK),
                             next.capture(),
                             any(Date.class));
      long waited = next.getValue().getTime() - service.now().getTime();
      assertTrue(Math.abs(waited - expectedMinutes[attempts - 1] * 60_000L) < 5_000L, "attempt " + attempts + " waits " + waited);
      org.mockito.Mockito.clearInvocations(storage);
    }
    service.runClaimed(claimedRow(4));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.FAILED),
                           eq(ScheduledSendError.NETWORK),
                           isNull(),
                           any(Date.class));
    assertEquals(1, notified.size(), "the owner is told once it has failed for good");
  }

  /**
   * A send whose connector's credentials provider is not installed is retried on the
   * same back-off as a failure to connect, and once the budget is spent it fails with
   * its own reason, which the owner is told: the provider is not available, not that
   * the mail server refused the credentials.
   *
   * @throws Exception never
   */
  @Test
  void aMissingCredentialsProviderIsRetriedThenFailsWithItsOwnReason() throws Exception {
    givenTheSendFails(ScheduledSendFailure.Kind.TRANSIENT, ScheduledSendError.PROVIDER_UNAVAILABLE);
    service.runClaimed(claimedRow(1));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.SCHEDULED),
                           eq(ScheduledSendError.PROVIDER_UNAVAILABLE),
                           any(Date.class),
                           any(Date.class));
    assertTrue(notified.isEmpty(), "nobody is told while it is retried");

    service.runClaimed(claimedRow(4));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.FAILED),
                           eq(ScheduledSendError.PROVIDER_UNAVAILABLE),
                           isNull(),
                           any(Date.class));
    assertEquals(1, notified.size());
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, "PROVIDER_UNAVAILABLE");
  }

  /**
   * A refusal fails at once and is notified with its reason code and the mail's subject;
   * a failure that may have reached the server is UNCERTAIN, its Sent-folder check due
   * shortly, never SCHEDULED, and not notified yet.
   *
   * @throws Exception never
   */
  @Test
  void aRefusalFailsAtOnceAndAnAmbiguousFailureIsUncertainNeverRetried() throws Exception {
    givenTheSendFails(ScheduledSendFailure.Kind.PERMANENT, ScheduledSendError.RECIPIENT_REFUSED);
    service.runClaimed(claimedRow(1));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.FAILED),
                           eq(ScheduledSendError.RECIPIENT_REFUSED),
                           isNull(),
                           any(Date.class));
    assertEquals(1, notified.size());
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, "RECIPIENT_REFUSED");
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.SUBJECT, "See you tomorrow");

    givenTheSendFails(ScheduledSendFailure.Kind.AMBIGUOUS, ScheduledSendError.UNCONFIRMED);
    service.runClaimed(claimedRow(1));
    ArgumentCaptor<Date> next = ArgumentCaptor.forClass(Date.class);
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.UNCERTAIN),
                           eq(ScheduledSendError.UNCONFIRMED),
                           next.capture(),
                           any(Date.class));
    assertTrue(next.getValue().after(new Date()), "its check is due later");
    verify(storage, never()).endRun(anyLong(),
                                    anyString(),
                                    any(),
                                    eq(ScheduledSendStatus.SCHEDULED),
                                    eq(ScheduledSendError.UNCONFIRMED),
                                    any(),
                                    any());
    assertEquals(1, notified.size(), "not notified before its check");
  }

  /**
   * An owner whose account is disabled, or whose mailbox can no longer connect, never
   * has a mail sent as them: FAILED, DISCONNECTED, notified.
   *
   * @throws Exception never
   */
  @Test
  void aDisabledOrDisconnectedOwnerNeverSendsAndIsNotified() throws Exception {
    when(storage.endRun(anyLong(), anyString(), any(), any(), any(), any(), any())).thenReturn(true);
    Identity disabled = new Identity(USER);
    disabled.setEnable(false);
    when(identityManager.getOrCreateUserIdentity(USER)).thenReturn(disabled);
    service.runClaimed(claimedRow(1));
    when(identityManager.getOrCreateUserIdentity(USER)).thenReturn(enabled());
    when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(false);
    service.runClaimed(claimedRow(1));

    verify(emailBoxService, never()).sendStoredDraft(anyString(), anyString(), any());
    verify(storage, times(2)).endRun(eq(31L),
                                     eq("node-a"),
                                     eq(NOW),
                                     eq(ScheduledSendStatus.FAILED),
                                     eq(ScheduledSendError.DISCONNECTED),
                                     isNull(),
                                     any(Date.class));
    assertEquals(2, notified.size());
  }

  /**
   * The first tick after a boot makes this node's interrupted sends UNCERTAIN (never
   * SCHEDULED), every tick does so for claims older than a send can take, and a mail
   * recorded SENT whose draft was not removed is cleaned up, never sent.
   *
   * @throws Exception never
   */
  @Test
  void aBootRecoversInterruptedSendsAsUncertainAndCleansUpSentOnes() throws Exception {
    ReflectionTestUtils.setField(service, "recovered", false);
    EmailScheduledSend sent = claimedRow(1);
    sent.setStatus(ScheduledSendStatus.SENT);
    when(storage.findSentBefore(any(Date.class), eq(100))).thenReturn(List.of(sent));

    service.dispatchDue();
    service.dispatchDue();

    verify(storage, times(1)).markUncertainOf(eq("node-a"), any(), any(Date.class));
    verify(storage, times(2)).markStaleUncertain(any(Date.class), any(), any(Date.class));
    verify(emailBoxService, times(2)).deleteSentScheduledDraft(USER, LOCAL_ID);
    verify(emailBoxService, never()).sendStoredDraft(anyString(), anyString(), any());
  }

  /**
   * An uncertain mail's check: found in the Sent folder, it is recorded SENT under the
   * check's claim and its draft removed; not found, the owner is told; never a send.
   *
   * @throws Exception never
   */
  @Test
  void anUncertainMailIsResolvedByTheSentFolderNeverBySendingAgain() throws Exception {
    EmailScheduledSend checked = claimedRow(1);
    checked.setStatus(ScheduledSendStatus.UNCERTAIN);
    when(emailBoxService.isInSentFolder(USER, "<draft@example.org>")).thenReturn(true);
    when(storage.markCheckedSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class))).thenReturn(true);
    service.runCheck(checked);
    verify(emailBoxService).deleteSentScheduledDraft(USER, LOCAL_ID);
    assertTrue(notified.isEmpty());

    when(emailBoxService.isInSentFolder(USER, "<draft@example.org>")).thenThrow(new IllegalStateException("imap down"));
    service.runCheck(checked);
    assertEquals(1, notified.size(), "unresolved: the owner decides");
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, "UNCONFIRMED");
    verify(emailBoxService, never()).sendStoredDraft(anyString(), anyString(), any());
  }

  /**
   * "Send now" shares the dispatcher's claim: when it does not land, the owner is told
   * why -- no such mail (404), being sent (409), or uncertain (409, its own code).
   *
   * @throws Exception never
   */
  @Test
  void sendNowAndTheOtherActionsAnswerWhyTheyDidNotLand() throws Exception {
    when(storage.claimNow(eq(USER), eq(LOCAL_ID), eq("node-a"), any(Date.class))).thenReturn(false);
    when(storage.get(USER, LOCAL_ID)).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> service.sendNow(LOCAL_ID, null, USER));
    assertThrows(ObjectNotFoundException.class, () -> service.cancel(LOCAL_ID, USER));

    EmailScheduledSend sending = claimedRow(1);
    when(storage.get(USER, LOCAL_ID)).thenReturn(sending);
    assertEquals(ScheduledSendConflictException.SENDING,
                 assertThrows(ScheduledSendConflictException.class, () -> service.sendNow(LOCAL_ID, null, USER)).getMessage());
    assertEquals(ScheduledSendConflictException.SENDING,
                 assertThrows(ScheduledSendConflictException.class, () -> service.cancel(LOCAL_ID, USER)).getMessage());
    long at = service.now().getTime() + 3_600_000L;
    sending.setStatus(ScheduledSendStatus.UNCERTAIN);
    assertEquals(EmailScheduledSendService.UNCERTAIN_CONFLICT,
                 assertThrows(ScheduledSendConflictException.class, () -> service.reschedule(LOCAL_ID, at, "UTC", USER))
                                                                                                                  .getMessage());
    when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(false);
    assertThrows(IllegalAccessException.class, () -> service.sendNow(LOCAL_ID, null, USER));
  }

  /**
   * "Send now" that lands sends on the caller's thread and answers SENT once the row is
   * gone with its draft.
   *
   * @throws Exception never
   */
  @Test
  void aSendNowThatLandsSendsAtOnceAndAnswersSent() throws Exception {
    EmailScheduledSend claimed = claimedRow(1);
    when(storage.claimNow(eq(USER), eq(LOCAL_ID), eq("node-a"), any(Date.class))).thenReturn(true);
    when(storage.get(USER, LOCAL_ID)).thenReturn(claimed, claimed, (EmailScheduledSend) null);
    ScheduledEmail result = service.sendNow(LOCAL_ID, null, USER);
    verify(emailBoxService, times(1)).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    assertEquals(ScheduledSendStatus.SENT, result.getStatus());
  }

  /**
   * EXO-98514 -- a "Send now" that names the text it was shown claims the mail and compares
   * that text in one transaction, whose refusal gives the claim back: a newer text is not
   * sent, the text read is.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aSendNowOfATextChangedSinceItWasReadSendsNothing() throws Exception {
    EmailScheduledSend claimed = claimedRow(1);
    Email stored = draft();
    stored.setDraftRevision(4L);
    when(storage.get(USER, LOCAL_ID)).thenReturn(claimed);
    when(storage.claimNow(eq(USER), eq(LOCAL_ID), eq("node-a"), any(Date.class))).thenReturn(true);
    when(emailBoxService.changeScheduleIfDraftSays(eq(LOCAL_ID),
                                                   eq(USER),
                                                   any(EmailBoxService.ScheduleTaker.class),
                                                   any(java.util.function.Consumer.class))).thenAnswer(invocation -> {
                                                     invocation.getArgument(2, EmailBoxService.ScheduleTaker.class).take();
                                                     invocation.getArgument(3, java.util.function.Consumer.class).accept(stored);
                                                     return stored;
                                                   });

    assertEquals(ScheduledSendConflictException.CHANGED_ELSEWHERE,
                 assertThrows(ScheduledSendConflictException.class, () -> service.sendNow(LOCAL_ID, 3L, USER)).getMessage());
    verify(emailBoxService, never()).sendStoredDraft(any(), any(), any());
    assertTrue(((java.util.Set<?>) ReflectionTestUtils.getField(service, "inFlight")).isEmpty());

    service.sendNow(LOCAL_ID, 4L, USER);
    verify(storage, times(2)).claimNow(eq(USER), eq(LOCAL_ID), eq("node-a"), any(Date.class));
    verify(emailBoxService, times(1)).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
  }

  /**
   * EXO-90595 -- a mail written in a mailbox no longer shared with its owner fails for
   * good, and the owner is told why, with the notification every refused scheduled mail
   * sends.
   *
   * @throws Exception never
   */
  @Test
  void aMailWhoseMailboxIsNoLongerSharedFailsAndItsOwnerIsToldWhy() throws Exception {
    givenTheSendFails(ScheduledSendFailure.Kind.PERMANENT, ScheduledSendError.MAILBOX_UNSHARED);
    service.runClaimed(claimedRow(1));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.FAILED),
                           eq(ScheduledSendError.MAILBOX_UNSHARED),
                           isNull(),
                           any(Date.class));
    assertEquals(1, notified.size());
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, "MAILBOX_UNSHARED");
  }

  /**
   * EXO-90584, PO decision Q-5 -- a mail scheduled in the mailbox owner's name whose
   * consent was withdrawn or narrowed fails for good, and its writer is told why with
   * the notification every refused scheduled mail sends; it is never sent in the
   * writer's own name instead (the send decides that; here nothing retries it).
   *
   * @throws Exception never
   */
  @Test
  void aMailWhoseNameIsNoLongerAllowedFailsAndItsWriterIsToldWhy() throws Exception {
    givenTheSendFails(ScheduledSendFailure.Kind.PERMANENT, ScheduledSendError.SEND_MODE_WITHDRAWN);
    service.runClaimed(claimedRow(1));
    verify(storage).endRun(eq(31L),
                           eq("node-a"),
                           eq(NOW),
                           eq(ScheduledSendStatus.FAILED),
                           eq(ScheduledSendError.SEND_MODE_WITHDRAWN),
                           isNull(),
                           any(Date.class));
    assertEquals(1, notified.size());
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, "SEND_MODE_WITHDRAWN");
  }

  /**
   * EXO-90595 -- a scheduled mail of a shared mailbox that went out but whose copy could
   * not be filed in the owner's Sent tells its sender so, through the scheduled-mail
   * notification with a reason of its own; nothing about the send is recorded as a
   * failure. A copy that was filed tells nothing.
   *
   * @throws Exception never
   */
  @Test
  void aSentMailWhoseOwnerCopyFailedTellsItsSenderAndStaysSent() throws Exception {
    when(emailBoxService.sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class)))
                                                                                    .thenReturn(new EmailBoxService.StoredDraftSent("See you tomorrow",
                                                                                                                                    OwnerCopy.FILED))
                                                                                    .thenReturn(new EmailBoxService.StoredDraftSent("See you tomorrow",
                                                                                                                                    OwnerCopy.FAILED));
    service.runClaimed(claimedRow(1));
    assertTrue(notified.isEmpty(), "a filed copy tells nothing");

    service.runClaimed(claimedRow(1));

    assertEquals(1, notified.size());
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.REASON, EmailScheduledSendService.OWNER_COPY_FAILED_REASON);
    verify(notified.get(0)).append(ScheduledEmailFailedNotificationPlugin.SUBJECT, "See you tomorrow");
    verify(storage, never()).endRun(anyLong(), anyString(), any(), any(), any(), any(), any());
  }

  /**
   * EXO-90595 -- the "Scheduled" view names the shared mailbox each mail was written in,
   * as the writer's own share resolves it, an ended one included (marked no longer
   * shared); a mail of the owner's own mailbox names none, and a share that no longer
   * resolves at all still reads as not shared rather than as the owner's own. A share is
   * looked up once for the page, however many of its mails are listed.
   *
   * @throws Exception never
   */
  @Test
  void theScheduledViewNamesTheMailboxEachMailWasWrittenIn() throws Exception {
    EmailScheduledSend own = claimedRow(0);
    EmailScheduledSend shared = claimedRow(0);
    shared.setEmailId(10L);
    EmailScheduledSend unresolved = claimedRow(0);
    unresolved.setEmailId(11L);
    EmailScheduledSend sameShare = claimedRow(0);
    sameShare.setEmailId(12L);
    when(storage.getListed(USER, 0, 20)).thenReturn(List.of(own, shared, unresolved, sameShare));
    Email ownDraft = draft();
    Email sharedDraft = draft();
    sharedDraft.setSendDelegationId(100L);
    sharedDraft.setSendMode("ON_BEHALF");
    ownDraft.setSendMode("NONE");
    Email unresolvedDraft = draft();
    unresolvedDraft.setSendDelegationId(7L);
    Email sameShareDraft = draft();
    sameShareDraft.setSendDelegationId(100L);
    when(emailBoxStorage.getListedEmailsByIds(eq(USER), anyList())).thenReturn(Map.of(9L,
                                                                                      ownDraft,
                                                                                      10L,
                                                                                      sharedDraft,
                                                                                      11L,
                                                                                      unresolvedDraft,
                                                                                      12L,
                                                                                      sameShareDraft));
    DraftMailbox anne = new DraftMailbox(100L, "Anne Dupont", "anne@example.org", false);
    when(emailDelegationService.draftMailboxes(eq(USER), anyCollection())).thenReturn(Map.of(100L,
                                                                                             anne,
                                                                                             7L,
                                                                                             new DraftMailbox(7L, null, null, false)));

    List<ScheduledEmail> listed = service.getScheduledEmails(USER, 0, 20);

    assertNull(listed.get(0).getMailbox(), "the owner's own mailbox");
    assertEquals(anne, listed.get(1).getMailbox());
    assertEquals(new DraftMailbox(7L, null, null, false), listed.get(2).getMailbox());
    assertEquals(anne, listed.get(3).getMailbox());
    assertEquals("ON_BEHALF", listed.get(1).getSendMode(), "the name it goes out in from that mailbox (EXO-90584)");
    assertNull(listed.get(0).getSendMode(), "none named for the owner's own mailbox");
    verify(emailDelegationService, times(1)).draftMailboxes(eq(USER), anyCollection());
  }

  /**
   * The clock is the database's, to the second, when it is close to this JVM's; a
   * database clock hours away (a session time zone the driver does not expect) is not
   * trusted, and this JVM's is used.
   */
  @Test
  void theDatabaseClockIsUsedToTheSecondUnlessItIsHoursAway() {
    long jvm = System.currentTimeMillis();
    when(storage.currentTimestamp()).thenReturn(new Date(jvm - 20_000L));
    Date near = service.now();
    assertEquals(0, near.getTime() % 1000);
    assertTrue(Math.abs(near.getTime() - (jvm - 20_000L)) < 1500L, "the database clock, truncated");

    when(storage.currentTimestamp()).thenReturn(new Date(jvm + 2 * 3_600_000L));
    assertTrue(Math.abs(service.now().getTime() - System.currentTimeMillis()) < 2000L, "this JVM's clock");
  }

  /**
   * Makes the mailbox service's stored send fail with a classified failure.
   *
   * @param kind what it means
   * @param error the code
   * @throws Exception never
   */
  private void givenTheSendFails(ScheduledSendFailure.Kind kind, ScheduledSendError error) throws Exception {
    doThrow(new ScheduledSendFailure(kind, error, null)).when(emailBoxService)
                                                         .sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    lenient().when(storage.endRun(anyLong(), anyString(), any(), any(), any(), any(), any())).thenReturn(true);
  }

  // ---------------------------------------------------------------------------------
  // Undo send (EXO-90837)
  // ---------------------------------------------------------------------------------

  /**
   * A send with an Undo freezes the draft through the scheduling's own path into a HELD
   * row -- no zone, not counted against the limit -- that is not due while the freeze
   * runs (no dispatcher may claim it then), and whose wait of the sender's stored length
   * starts once the freeze is over, with this node's timer armed for just after it.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aSendWithAnUndoHoldsTheDraftForTheStoredWaitAndArmsTheTimer() throws Exception {
    storeUndoDelay(20);
    Email saved = draft();
    saved.setId(9L);
    when(emailBoxService.scheduleDraft(any(Email.class), eq(USER), any())).thenAnswer(invocation -> {
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(2);
      return scheduler.apply(saved);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> {
      EmailScheduledSend row = invocation.getArgument(0);
      row.setId(41L);
      return row;
    });
    when(storage.startHeldWait(eq(41L), any(Date.class), any(Date.class))).thenReturn(true);
    long before = service.now().getTime();

    UndoableSend held = service.sendUndoable(draft(), USER);

    ArgumentCaptor<EmailScheduledSend> row = ArgumentCaptor.forClass(EmailScheduledSend.class);
    verify(storage).create(row.capture());
    assertEquals(ScheduledSendStatus.HELD, row.getValue().getStatus());
    assertEquals(9L, row.getValue().getEmailId());
    assertNull(row.getValue().getTimeZone());
    assertTrue(row.getValue().getNextAttemptDate().getTime() >= before + 20_000 + EmailScheduledSendService.HELD_FREEZE_MARGIN_MS,
               "not due while the draft is frozen");
    ArgumentCaptor<Date> due = ArgumentCaptor.forClass(Date.class);
    ArgumentCaptor<Date> started = ArgumentCaptor.forClass(Date.class);
    org.mockito.InOrder order = org.mockito.Mockito.inOrder(emailBoxService, storage, heldTimer);
    order.verify(emailBoxService).scheduleDraft(any(Email.class), eq(USER), any());
    order.verify(storage).startHeldWait(eq(41L), due.capture(), started.capture());
    assertEquals(started.getValue().getTime() + 20_000, due.getValue().getTime(), "the wait starts once the draft is frozen");
    assertEquals(LOCAL_ID, held.getDraftLocalId());
    assertEquals(due.getValue().getTime(), held.getSendDate());
    assertEquals(20, held.getDelaySeconds());
    verify(storage, never()).countListed(anyString());
    order.verify(heldTimer).schedule(any(Runnable.class), eq(20_000L + EmailScheduledSendService.HELD_TIMER_SLACK_MS),
                                     eq(TimeUnit.MILLISECONDS));
  }

  /**
   * A held mail claimed before its wait could start -- only a freeze longer than its
   * margin allows it -- is on its way: no timer is armed for it, and the send is answered
   * as held all the same, its Undo then saying it is too late.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aHeldMailClaimedBeforeItsWaitStartedArmsNoTimer() throws Exception {
    storeUndoDelay(5);
    Email saved = draft();
    saved.setId(9L);
    when(emailBoxService.scheduleDraft(any(Email.class), eq(USER), any())).thenAnswer(invocation -> {
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(2);
      return scheduler.apply(saved);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> {
      EmailScheduledSend row = invocation.getArgument(0);
      row.setId(41L);
      return row;
    });
    when(storage.startHeldWait(eq(41L), any(Date.class), any(Date.class))).thenReturn(false);
    assertEquals(5, service.sendUndoable(draft(), USER).getDelaySeconds());
    verifyNoInteractions(heldTimer);
  }

  /**
   * A send with an Undo is refused as such when the sender turned the Undo off, without
   * a recipient, or from a mailbox the sender may not use -- the access first -- and
   * nothing is frozen nor armed.
   */
  @Test
  void aSendWithAnUndoIsRefusedWhenOffOrInvalidAndFreezesNothing() {
    storeUndoDelay(0);
    assertRefused(EmailScheduledSendService.UNDO_SEND_OFF, () -> service.sendUndoable(draft(), USER));
    storeUndoDelay(5);
    Email noRecipient = draft();
    noRecipient.setTo(List.of());
    assertRefused(EmailScheduledSendService.RECIPIENTS_MANDATORY, () -> service.sendUndoable(noRecipient, USER));
    when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(false);
    assertThrows(IllegalAccessException.class, () -> service.sendUndoable(draft(), USER));
    verifyNoInteractions(emailBoxService, heldTimer);
  }

  /**
   * A failure to start the wait once the draft is frozen is answered as a failure, and
   * so the mail is taken back while it still waits: never "the send failed" about a mail
   * that then goes out on its own.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aWaitThatCannotStartTakesTheMailBackAndFails() throws Exception {
    storeUndoDelay(10);
    Email saved = draft();
    saved.setId(9L);
    when(emailBoxService.scheduleDraft(any(Email.class), eq(USER), any())).thenAnswer(invocation -> {
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(2);
      return scheduler.apply(saved);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> {
      EmailScheduledSend row = invocation.getArgument(0);
      row.setId(41L);
      return row;
    });
    when(storage.startHeldWait(eq(41L), any(Date.class), any(Date.class))).thenThrow(new IllegalStateException("database"));
    assertThrows(IllegalStateException.class, () -> service.sendUndoable(draft(), USER));
    verify(storage).deleteWaiting(41L);
    verifyNoInteractions(heldTimer);
  }

  /**
   * The timer sends a held mail whose wait is over through the dispatcher's claim, from
   * HELD, on this node, and the run records it sent under that claim.
   *
   * @throws Exception never
   */
  @Test
  void theTimerSendsAHeldMailThroughTheSameClaim() throws Exception {
    when(storage.get(41L)).thenReturn(heldRow(new Date(System.currentTimeMillis() - 2000)), claimedRow(1));
    when(storage.claim(eq(41L), eq("node-a"), any(Date.class), eq(ScheduledSendStatus.HELD))).thenReturn(true);
    doAnswer(invocation -> {
      ((Runnable) invocation.getArgument(2)).run();
      return null;
    }).when(emailBoxService).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    when(storage.markSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class))).thenReturn(true);

    service.dispatchHeldNow(41L, 0);

    verify(emailBoxService).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));
    verify(storage).markSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class));
    verifyNoInteractions(heldTimer);
  }

  /**
   * The timer leaves alone a mail no longer held -- taken back by its Undo, or claimed
   * by another node first -- and a claim another node won sends nothing here.
   *
   * @throws Exception never
   */
  @Test
  void theTimerLeavesAMailTakenBackOrClaimedElsewhereAlone() throws Exception {
    when(storage.get(41L)).thenReturn(null);
    service.dispatchHeldNow(41L, 0);
    when(storage.get(41L)).thenReturn(claimedRow(1));
    service.dispatchHeldNow(41L, 0);
    verify(storage, never()).claim(anyLong(), anyString(), any(Date.class), any(ScheduledSendStatus.class));

    when(storage.get(41L)).thenReturn(heldRow(new Date(System.currentTimeMillis() - 2000)));
    when(storage.claim(eq(41L), eq("node-a"), any(Date.class), eq(ScheduledSendStatus.HELD))).thenReturn(false);
    service.dispatchHeldNow(41L, 0);
    verify(emailBoxService, never()).sendStoredDraft(anyString(), anyString(), any(Runnable.class));
    verifyNoInteractions(heldTimer);
  }

  /**
   * A timer firing before the mail is due on the database's clock, or onto a full pool,
   * is armed again rather than dropped -- and past its budget it leaves the mail to the
   * dispatcher's next tick instead of looping. Nothing is claimed early.
   */
  @Test
  void anEarlyOrBlockedTimerIsArmedAgainWithinItsBudget() {
    when(storage.get(41L)).thenReturn(heldRow(new Date(System.currentTimeMillis() + 5000)));
    service.dispatchHeldNow(41L, 0);
    ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
    verify(heldTimer).schedule(any(Runnable.class), delay.capture(), eq(TimeUnit.MILLISECONDS));
    assertTrue(delay.getValue() > 3000 && delay.getValue() <= 6000 + EmailScheduledSendService.HELD_TIMER_SLACK_MS,
               "armed for when it is due: " + delay.getValue());

    InlineExecutor full = new InlineExecutor(2);
    full.active = 2;
    ReflectionTestUtils.setField(service, "executor", full);
    when(storage.get(41L)).thenReturn(heldRow(new Date(System.currentTimeMillis() - 2000)));
    service.dispatchHeldNow(41L, 3);
    verify(heldTimer).schedule(any(Runnable.class), eq(EmailScheduledSendService.HELD_RETRY_MS), eq(TimeUnit.MILLISECONDS));

    service.dispatchHeldNow(41L, EmailScheduledSendService.HELD_MAX_REARMS);
    verify(heldTimer, times(2)).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS));
    verify(storage, never()).claim(anyLong(), anyString(), any(Date.class), any(ScheduledSendStatus.class));
  }

  /**
   * A timer that cannot run (the node is stopping) is not an error: the mail stays held
   * for the dispatcher's next tick.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aStoppedTimerLeavesTheMailToTheTick() throws Exception {
    storeUndoDelay(10);
    Email saved = draft();
    saved.setId(9L);
    when(emailBoxService.scheduleDraft(any(Email.class), eq(USER), any())).thenAnswer(invocation -> {
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(2);
      return scheduler.apply(saved);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> {
      EmailScheduledSend row = invocation.getArgument(0);
      row.setId(41L);
      return row;
    });
    when(storage.startHeldWait(eq(41L), any(Date.class), any(Date.class))).thenReturn(true);
    when(heldTimer.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenThrow(new RejectedExecutionException());
    assertEquals(10, service.sendUndoable(draft(), USER).getDelaySeconds());
  }

  /**
   * The timer is the container's entry point on its thread: the annotation-removed
   * mutant leaves the work without a container, which a test calling the method cannot
   * show, so it is pinned here.
   *
   * @throws Exception never
   */
  @Test
  void theTimerRunsInAContainer() throws Exception {
    assertTrue(EmailScheduledSendService.class.getMethod("dispatchHeld", long.class, int.class)
                                              .isAnnotationPresent(ContainerTransactional.class));
  }

  /**
   * The dispatcher's tick sends the held mails a stopped node left behind, first, from
   * HELD; and a held row the pool refuses goes back to HELD, out of the "Scheduled" view,
   * never to SCHEDULED.
   *
   * @throws Exception never
   */
  @Test
  void theTickSendsHeldMailsFirstAndGivesARefusedOneBackAsHeld() throws Exception {
    EmailScheduledSend claimed = claimedRow(1);
    when(storage.findDueHeld(any(Date.class), anyInt())).thenReturn(List.of(41L));
    when(storage.claim(eq(41L), eq("node-a"), any(Date.class), eq(ScheduledSendStatus.HELD))).thenReturn(true);
    when(storage.get(41L)).thenReturn(claimed);
    when(storage.markSent(eq(31L), eq("node-a"), eq(NOW), any(Date.class))).thenReturn(true);
    doAnswer(invocation -> {
      ((Runnable) invocation.getArgument(2)).run();
      return null;
    }).when(emailBoxService).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));

    assertEquals(1, service.dispatchDue());
    org.mockito.InOrder order = org.mockito.Mockito.inOrder(storage);
    order.verify(storage).findDueHeld(any(Date.class), anyInt());
    order.verify(storage).findDueToSend(any(Date.class), anyInt());
    verify(emailBoxService).sendStoredDraft(eq(USER), eq(LOCAL_ID), any(Runnable.class));

    ReflectionTestUtils.setField(service, "executor", new RejectingExecutor());
    assertEquals(0, service.dispatchDue());
    verify(storage).endRun(eq(31L), eq("node-a"), eq(NOW), eq(ScheduledSendStatus.HELD), isNull(), eq(NOW), any(Date.class));
    verify(storage, never()).endRun(anyLong(), anyString(), any(), eq(ScheduledSendStatus.SCHEDULED), any(), any(), any());
  }

  /**
   * The Undo takes the mail back and answers its draft as it was frozen; a mail being
   * sent or sent is a conflict saying so, one that may have gone says that, and a mail
   * the sender has no such row for is not found. Never another user's: the row is
   * looked up by the caller's name.
   *
   * @throws Exception never
   */
  @Test
  void anUndoAnswersTheDraftOrWhyItCameTooLate() throws Exception {
    Email stored = draft();
    when(storage.cancelUndoable(USER, LOCAL_ID)).thenReturn(true);
    when(emailBoxStorage.getDraftByLocalId(USER, LOCAL_ID)).thenReturn(stored);
    assertEquals(stored, service.undoSend(LOCAL_ID, USER));

    when(storage.cancelUndoable(USER, LOCAL_ID)).thenReturn(false);
    when(storage.get(USER, LOCAL_ID)).thenReturn(claimedRow(1));
    assertEquals(ScheduledSendConflictException.SENDING,
                 assertThrows(ScheduledSendConflictException.class, () -> service.undoSend(LOCAL_ID, USER)).getMessage());
    EmailScheduledSend uncertain = claimedRow(1);
    uncertain.setStatus(ScheduledSendStatus.UNCERTAIN);
    when(storage.get(USER, LOCAL_ID)).thenReturn(uncertain);
    assertEquals(EmailScheduledSendService.UNCERTAIN_CONFLICT,
                 assertThrows(ScheduledSendConflictException.class, () -> service.undoSend(LOCAL_ID, USER)).getMessage());
    when(storage.get(USER, LOCAL_ID)).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> service.undoSend(LOCAL_ID, USER));

    UserEmailSetting mallorySetting = userEmailSettingService.getUserEmailSetting(USER);
    when(userEmailSettingService.getUserEmailSetting("mallory")).thenReturn(mallorySetting);
    when(storage.cancelUndoable("mallory", LOCAL_ID)).thenReturn(false);
    assertThrows(ObjectNotFoundException.class, () -> service.undoSend(LOCAL_ID, "mallory"));
    verify(emailBoxStorage, never()).getDraftByLocalId(eq("mallory"), anyString());
  }

  /**
   * The Undo preference: ten seconds by default, the stored wait when it is one offered,
   * the default again for a wait no longer offered or an unreadable document; the offered
   * waits always answered.
   */
  @Test
  void theUndoPreferenceDefaultsToTenSecondsAndAnswersTheOfferedWaits() {
    assertEquals(new UndoSendSettings(10, EmailScheduledSendService.UNDO_SEND_DELAYS), service.getUndoSendSettings(USER));
    storeUndoDelay(20);
    assertEquals(20, service.getUndoSendSettings(USER).getDelaySeconds());
    storeUndoDelay(0);
    assertEquals(0, service.getUndoSendSettings(USER).getDelaySeconds(), "off is a choice, not a missing one");
    storeUndoDelay(7);
    assertEquals(10, service.getUndoSendSettings(USER).getDelaySeconds());
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            EmailScheduledSendService.UNDO_SEND_SETTINGS_KEY)).thenAnswer(invocation -> SettingValue.create("{not json"));
    assertEquals(10, service.getUndoSendSettings(USER).getDelaySeconds());
    assertEquals(List.of(0, 5, 10, 20, 30), service.getUndoSendSettings(USER).getAllowedDelays());
  }

  /**
   * Only an offered wait is stored, as the wait alone; anything else is refused with its
   * code and nothing is written.
   */
  @Test
  void onlyAnOfferedWaitIsStored() {
    assertRefused(EmailScheduledSendService.UNDO_SEND_INVALID_DELAY,
                  () -> service.saveUndoSendSettings(USER, new UndoSendSettings(7, null)));
    assertRefused(EmailScheduledSendService.UNDO_SEND_INVALID_DELAY, () -> service.saveUndoSendSettings(USER, null));
    verify(settingService, never()).set(any(), any(), anyString(), any());

    service.saveUndoSendSettings(USER, new UndoSendSettings(30, List.of(1, 2)));
    ArgumentCaptor<SettingValue<?>> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(EmailScheduledSendService.UNDO_SEND_SETTINGS_KEY),
                               stored.capture());
    UndoSendSettings written = JsonUtils.fromJsonString(stored.getValue().getValue().toString(), UndoSendSettings.class);
    assertEquals(30, written.getDelaySeconds());
    assertNull(written.getAllowedDelays(), "the offered waits are the server's, never stored");
  }

  /**
   * States the sender's stored Undo wait.
   *
   * @param seconds the wait
   */
  private void storeUndoDelay(int seconds) {
    lenient().when(settingService.get(Context.USER.id(USER),
                                      UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                      EmailScheduledSendService.UNDO_SEND_SETTINGS_KEY))
             .thenAnswer(invocation -> SettingValue.create(JsonUtils.toJsonString(new UndoSendSettings(seconds, null))));
  }

  /**
   * A row held for its Undo, due at an instant.
   *
   * @param due the end of its wait
   * @return the row
   */
  private EmailScheduledSend heldRow(Date due) {
    return new EmailScheduledSend(41L, 9L, USER, LOCAL_ID, due, null, ScheduledSendStatus.HELD, due, 0, null, null, null, NOW, NOW);
  }

  /**
   * A row claimed by node-a at {@link #NOW}.
   *
   * @param attempts its attempt count after the claim
   * @return the row
   */
  private EmailScheduledSend claimedRow(int attempts) {
    return new EmailScheduledSend(31L,
                                  9L,
                                  USER,
                                  LOCAL_ID,
                                  NOW,
                                  "UTC",
                                  ScheduledSendStatus.SENDING,
                                  NOW,
                                  attempts,
                                  "node-a",
                                  NOW,
                                  null,
                                  NOW,
                                  NOW);
  }

  /**
   * A composed draft with a recipient.
   *
   * @return the draft
   */
  private Email draft() {
    Email draft = new Email();
    draft.setDraftLocalId(LOCAL_ID);
    draft.setSubject("See you tomorrow");
    draft.setContent(new EmailContent("<p>at eight</p>", null, null));
    draft.setTo(List.of(new EmailRecipient("Bob", "bob@example.org", null, false)));
    return draft;
  }

  /**
   * An enabled identity of the owner.
   *
   * @return the identity
   */
  private Identity enabled() {
    Identity identity = new Identity(USER);
    identity.setEnable(true);
    return identity;
  }

  /**
   * EXO-91996 -- a draft scheduled as stored is validated against the clock before the
   * mailbox service is called, then scheduled through its stored-draft path: the
   * caller's check runs on the stored row first, a stored row with no recipient is
   * refused, and a valid one gets a SCHEDULED row due at the chosen instant.
   *
   * @throws Exception never
   */
  @Test
  @SuppressWarnings("unchecked")
  void aDraftScheduledAsStoredIsCheckedOnTheStoredRowThenScheduled() throws Exception {
    long at = service.now().getTime() + 3_600_000L;
    assertRefused(EmailScheduledSendService.DATE_TOO_SOON,
                  () -> service.scheduleAsStored(LOCAL_ID, service.now().getTime() + 30_000, "UTC", USER, row -> {
                  }));
    assertRefused(EmailScheduledSendService.INVALID_TIME_ZONE, () -> service.scheduleAsStored(LOCAL_ID, at, "Mars/Olympus", USER, row -> {
    }));
    verify(emailBoxService, never()).scheduleDraftAsStored(anyString(), anyString(), any(), any());

    Email stored = draft();
    stored.setId(9L);
    when(emailBoxService.scheduleDraftAsStored(eq(LOCAL_ID), eq(USER), any(), any())).thenAnswer(invocation -> {
      Consumer<Email> check = invocation.getArgument(2);
      check.accept(stored);
      Function<Email, EmailScheduledSend> scheduler = invocation.getArgument(3);
      return scheduler.apply(stored);
    });
    when(storage.create(any(EmailScheduledSend.class))).thenAnswer(invocation -> invocation.getArgument(0));
    List<Email> checked = new ArrayList<>();

    ScheduledEmail scheduled = service.scheduleAsStored(LOCAL_ID, at, "Europe/Paris", USER, checked::add);

    assertEquals(List.of(stored), checked);
    ArgumentCaptor<EmailScheduledSend> row = ArgumentCaptor.forClass(EmailScheduledSend.class);
    verify(storage).create(row.capture());
    assertEquals(9L, row.getValue().getEmailId());
    assertEquals(ScheduledSendStatus.SCHEDULED, row.getValue().getStatus());
    assertEquals(at, row.getValue().getScheduledDate().getTime());
    assertEquals("Europe/Paris", scheduled.getTimeZone());

    assertRefused("refused", () -> service.scheduleAsStored(LOCAL_ID, at, "UTC", USER, refused -> {
      throw new IllegalArgumentException("refused");
    }));
    stored.setTo(List.of());
    assertRefused(EmailScheduledSendService.RECIPIENTS_MANDATORY, () -> service.scheduleAsStored(LOCAL_ID, at, "UTC", USER, checked::add));
    verify(storage, times(1)).create(any(EmailScheduledSend.class));
  }

  /**
   * EXO-91996 -- one scheduled mail is read as the view lists it, and a handle that
   * names none of the owner's is not found.
   *
   * @throws Exception never
   */
  @Test
  void oneScheduledMailIsReadAsTheViewListsIt() throws Exception {
    EmailScheduledSend row = new EmailScheduledSend();
    row.setUserId(USER);
    row.setDraftLocalId(LOCAL_ID);
    row.setScheduledDate(NOW);
    row.setTimeZone("Europe/Paris");
    row.setStatus(ScheduledSendStatus.SCHEDULED);
    when(storage.get(USER, LOCAL_ID)).thenReturn(row);

    ScheduledEmail scheduled = service.getScheduledEmail(LOCAL_ID, USER);

    assertEquals(LOCAL_ID, scheduled.getDraftLocalId());
    assertEquals("See you tomorrow", scheduled.getSubject());
    assertEquals(NOW.getTime(), scheduled.getScheduledDate());
    assertThrows(ObjectNotFoundException.class, () -> service.getScheduledEmail("other", USER));
    assertThrows(ObjectNotFoundException.class, () -> service.getScheduledEmail(" ", USER));
  }

  /**
   * EXO-91996 -- a checked reschedule or cancel changes the schedule first, then checks
   * the mail as its draft then stands, in the mailbox service's one transaction; a check
   * that refuses the mail is thrown from inside it, which undoes the change; a date is
   * judged before the transaction.
   *
   * @throws Exception never
   */
  @Test
  void aCheckedRescheduleOrCancelChangesTheScheduleThenChecksTheMailInOneTransaction() throws Exception {
    long at = service.now().getTime() + 3_600_000L;
    EmailScheduledSend row = new EmailScheduledSend();
    row.setUserId(USER);
    row.setDraftLocalId(LOCAL_ID);
    row.setScheduledDate(NOW);
    row.setTimeZone("UTC");
    row.setStatus(ScheduledSendStatus.SCHEDULED);
    when(storage.get(USER, LOCAL_ID)).thenReturn(row);
    Email editedDraft = draft();
    editedDraft.setSubject("Edited in the Email app");
    List<String> steps = new ArrayList<>();
    when(emailBoxService.changeScheduleIfDraftSays(eq(LOCAL_ID), eq(USER), any(), any())).thenAnswer(invocation -> {
      steps.add("transaction");
      ((EmailBoxService.ScheduleTaker) invocation.getArgument(2)).take();
      Consumer<Email> check = invocation.getArgument(3);
      check.accept(editedDraft);
      return editedDraft;
    });
    when(storage.reschedule(eq(USER), eq(LOCAL_ID), any(Date.class), eq("UTC"), any(Date.class))).thenAnswer(invocation -> {
      steps.add("reschedule");
      return true;
    });
    when(storage.cancelConfirmed(USER, LOCAL_ID)).thenAnswer(invocation -> {
      steps.add("cancel");
      return true;
    });
    Consumer<ScheduledEmail> check = mail -> steps.add("check " + mail.getSubject());

    service.reschedule(LOCAL_ID, at, "UTC", USER, check);
    service.cancel(LOCAL_ID, USER, check);

    assertEquals(List.of("transaction",
                         "reschedule",
                         "check Edited in the Email app",
                         "transaction",
                         "cancel",
                         "check Edited in the Email app"),
                 steps);
    verify(storage).reschedule(eq(USER), eq(LOCAL_ID), eq(new Date(at)), eq("UTC"), any(Date.class));

    Consumer<ScheduledEmail> refuse = mail -> {
      throw new IllegalArgumentException("refused");
    };
    assertRefused("refused", () -> service.reschedule(LOCAL_ID, at, "UTC", USER, refuse));
    assertRefused("refused", () -> service.cancel(LOCAL_ID, USER, refuse));

    assertRefused(EmailScheduledSendService.DATE_TOO_SOON,
                  () -> service.reschedule(LOCAL_ID, service.now().getTime() + 30_000, "UTC", USER, check));
    verify(emailBoxService, times(4)).changeScheduleIfDraftSays(eq(LOCAL_ID), eq(USER), any(), any());
    assertThrows(ObjectNotFoundException.class, () -> service.cancel("other", USER, check));
  }

  /**
   * EXO-91996 -- a checked cancel says the mail was UNCERTAIN exactly when the removal
   * took it in that state: the removal of a confirmed state runs first, the
   * UNCERTAIN-only one only when it took nothing, whatever the status read before the
   * transaction.
   *
   * @throws Exception never
   */
  @Test
  void aCheckedCancelSaysUncertainExactlyWhenTheRemovalTookAnUncertainMail() throws Exception {
    EmailScheduledSend row = new EmailScheduledSend();
    row.setUserId(USER);
    row.setDraftLocalId(LOCAL_ID);
    row.setScheduledDate(NOW);
    row.setTimeZone("UTC");
    row.setStatus(ScheduledSendStatus.SCHEDULED);
    when(storage.get(USER, LOCAL_ID)).thenReturn(row);
    when(emailBoxService.changeScheduleIfDraftSays(eq(LOCAL_ID), eq(USER), any(), any())).thenAnswer(invocation -> {
      ((EmailBoxService.ScheduleTaker) invocation.getArgument(2)).take();
      return draft();
    });

    // Read SCHEDULED, its run ended UNCERTAIN meanwhile: the confirmed removal takes
    // nothing, the UNCERTAIN-only one takes it.
    when(storage.cancelConfirmed(USER, LOCAL_ID)).thenReturn(false);
    when(storage.cancelUncertain(USER, LOCAL_ID)).thenReturn(true);
    assertEquals(ScheduledSendStatus.UNCERTAIN, service.cancel(LOCAL_ID, USER, mail -> {
    }).getStatus());
    InOrder order = inOrder(storage);
    order.verify(storage).cancelConfirmed(USER, LOCAL_ID);
    order.verify(storage).cancelUncertain(USER, LOCAL_ID);

    // Read UNCERTAIN, retried and ended in a confirmed state since: not said uncertain.
    when(storage.cancelConfirmed(USER, LOCAL_ID)).thenReturn(true);
    row.setStatus(ScheduledSendStatus.UNCERTAIN);
    assertNull(service.cancel(LOCAL_ID, USER, mail -> {
    }).getStatus(), "read UNCERTAIN before, removed in a confirmed state: not known, never UNCERTAIN");
    verify(storage, times(1)).cancelUncertain(USER, LOCAL_ID);

    // Read SCHEDULED, being sent at the first removal, back to SCHEDULED (a retry) before
    // the second: the confirmed removal, tried again, takes it.
    when(storage.cancelConfirmed(USER, LOCAL_ID)).thenReturn(false, true);
    when(storage.cancelUncertain(USER, LOCAL_ID)).thenReturn(false);
    row.setStatus(ScheduledSendStatus.SCHEDULED);
    assertEquals(ScheduledSendStatus.SCHEDULED, service.cancel(LOCAL_ID, USER, mail -> {
    }).getStatus());
    verify(storage, never()).cancel(USER, LOCAL_ID);
  }

  /**
   * Asserts a call is refused with a message code.
   *
   * @param code the code
   * @param call the call
   */
  private void assertRefused(String code, org.junit.jupiter.api.function.Executable call) {
    assertEquals(code, assertThrows(IllegalArgumentException.class, call).getMessage());
  }

  /**
   * A pool that refuses every task, as a full one does.
   */
  private static class RejectingExecutor extends ThreadPoolExecutor {

    /**
     * One thread, never used.
     */
    RejectingExecutor() {
      super(1, 1, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
    }

    /**
     * Refuses the task.
     *
     * @param command the task
     */
    @Override
    public void execute(Runnable command) {
      throw new RejectedExecutionException();
    }
  }

  /**
   * A pool that runs every task on the calling thread.
   */
  private static class InlineExecutor extends ThreadPoolExecutor {

    private int active;

    /**
     * @param threads the core and maximum size
     */
    InlineExecutor(int threads) {
      super(threads, threads, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(threads));
    }

    /**
     * Runs the task here and now.
     *
     * @param command the task
     */
    @Override
    public void execute(Runnable command) {
      command.run();
    }

    /**
     * The busy-thread count the test set.
     *
     * @return the stated number of running tasks
     */
    @Override
    public int getActiveCount() {
      return active;
    }
  }
}
