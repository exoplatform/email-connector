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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;

import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.model.CalendarInvitation;
import org.exoplatform.emailConnector.model.CalendarLanding;
import org.exoplatform.emailConnector.model.InvitationLanding;
import org.exoplatform.emailConnector.model.CalendarInvitationPerson;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailDelegation;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.HeldInvitation;
import org.exoplatform.emailConnector.model.HeldLookup;
import org.exoplatform.emailConnector.model.InvitationAnswer;
import org.exoplatform.emailConnector.model.InvitationProbe;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MessagePart;
import org.exoplatform.emailConnector.model.OwnerCopy;
import org.exoplatform.emailConnector.model.SendIdentity;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.utils.CalendarInvitationUtils;

/**
 * Calendar invitations in mail (EXO-90840): what the reader is shown, who may answer
 * from where, the REPLY that leaves, and what is remembered of it.
 */
@ExtendWith(MockitoExtension.class)
class CalendarInvitationServiceTest {

  private static final String     USER        = "john";

  private static final String     ME          = "testEmail@acme.com";

  private static final String     OWNER       = "alice@acme.com";

  private static final long       EMAIL_ID    = 12L;

  private static final String     SHARED_KEY  = "CUSTOM:7";

  @Mock
  private EmailBoxService         emailBoxService;

  @Mock
  private UserEmailSettingService userEmailSettingService;

  @Mock
  private EmailDelegationService  emailDelegationService;

  @Mock
  private SettingService          settingService;

  @Mock
  private InvitationLandingService invitationLandingService;

  @InjectMocks
  private CalendarInvitationService service;

  private Email                   email;

  /** The From addresses the server reads on the message; null for the stored From's. */
  private List<String>            authors;

  /**
   * The user's mailbox address, and a received invitation from Google in their inbox.
   *
   * @throws Exception never
   */
  @BeforeEach
  void setUp() throws Exception {
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress(ME);
    lenient().when(userEmailSettingService.getUserEmailSetting(USER)).thenReturn(setting);
    email = invitationMail(MailFolder.INBOX);
    lenient().when(emailBoxService.getOwnedEmailById(EMAIL_ID, USER)).thenReturn(email);
    givenTheCalendarPart("google-weekly-request.ics");
    // The calendar, when asked, answers that it holds nothing.
    lenient().when(invitationLandingService.lookUpHeld(any())).thenReturn(HeldLookup.answered(null));
  }

  /**
   * Clears the size cap a test may have set.
   */
  @AfterEach
  void clearTheCap() {
    System.clearProperty(CalendarInvitationService.MAX_BYTES_PROPERTY);
  }

  /**
   * A received REQUEST in the user's inbox is offered to be answered, for the address
   * the invitation lists them under, and its part is read capped.
   *
   * @throws Exception never
   */
  @Test
  void aReceivedInvitationIsOfferedToBeAnswered() throws Exception {
    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertTrue(invitation.isAnswerable());
    assertNull(invitation.getAnswerRefusal());
    assertEquals(ME, invitation.getAttendeeAddress());
    assertNull(invitation.getAnswer());
    assertEquals("Weekly <b>sync</b>", invitation.getSummary());
    verify(emailBoxService).readMessagePartAndAuthors(USER, email, "1.3", CalendarInvitationService.DEFAULT_MAX_BYTES);
  }

  /**
   * Nothing is offered where answering is not the user's to do or would confirm the
   * address to a spammer: Sent, Drafts, Junk, Trash, a draft, a scheduled mail, or an
   * event the user organises.
   *
   * @throws Exception never
   */
  @Test
  void nothingIsOfferedWhereAnsweringIsNotTheUsers() throws Exception {
    for (String folder : List.of(MailFolder.SENT, MailFolder.DRAFTS, MailFolder.JUNK, MailFolder.TRASH)) {
      email.setFolder(folder);
      assertFalse(service.getInvitation(EMAIL_ID, USER).isAnswerable(), folder);
    }
    email.setFolder(MailFolder.INBOX);
    email.setDraftLocalId("draft-1");
    assertFalse(service.getInvitation(EMAIL_ID, USER).isAnswerable(), "a draft");
    email.setDraftLocalId(null);
    email.setScheduled(true);
    assertFalse(service.getInvitation(EMAIL_ID, USER).isAnswerable(), "a scheduled mail");
    email.setScheduled(false);
    UserEmailSetting organizer = new UserEmailSetting();
    organizer.setEmailAddress("olivia@partner.example");
    when(userEmailSettingService.getUserEmailSetting(USER)).thenReturn(organizer);
    assertFalse(service.getInvitation(EMAIL_ID, USER).isAnswerable(), "the user's own event");

    email.setFolder(MailFolder.JUNK);
    when(userEmailSettingService.getUserEmailSetting(USER)).thenReturn(setting(ME));
    assertEquals(CalendarInvitationService.NOT_ANSWERABLE,
                 assertThrows(IllegalArgumentException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    verifyNothingSent();
  }

  /**
   * A cancellation is shown as cancelled, and cannot be answered.
   *
   * @throws Exception never
   */
  @Test
  void aCancellationIsShownAndNotAnswered() throws Exception {
    givenTheCalendarPart("allday-cancel.ics");

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertTrue(invitation.isCancelled());
    assertFalse(invitation.isAnswerable());
    assertEquals(CalendarInvitationService.CANCELLED,
                 assertThrows(IllegalArgumentException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED)).getMessage());
    verifyNothingSent();
  }

  /**
   * Somebody else's message, a message with no invitation, and one whose part is gone
   * are all "not found"; a part over the cap is too large; what is not a calendar is
   * unreadable.
   *
   * @throws Exception never
   */
  @Test
  void whatCannotBeShownSaysWhy() throws Exception {
    when(emailBoxService.getOwnedEmailById(13L, USER)).thenThrow(new IllegalAccessException("not yours"));
    assertThrows(ObjectNotFoundException.class, () -> service.getInvitation(13L, USER));
    assertThrows(ObjectNotFoundException.class, () -> service.respond(13L, USER, InvitationAnswer.ACCEPTED));

    when(emailBoxService.readMessagePartAndAuthors(eq(USER), any(), anyString(), anyLong())).thenReturn(null);
    assertThrows(ObjectNotFoundException.class, () -> service.getInvitation(EMAIL_ID, USER));

    when(emailBoxService.readMessagePartAndAuthors(eq(USER), any(), anyString(), anyLong()))
                                                                                    .thenThrow(new IllegalArgumentException(EmailBoxService.PART_TOO_LARGE));
    assertEquals(CalendarInvitationService.TOO_LARGE,
                 assertThrows(IllegalArgumentException.class, () -> service.getInvitation(EMAIL_ID, USER)).getMessage());

    doAnswer(invocation -> new MessagePart("<html>no calendar</html>".getBytes(StandardCharsets.UTF_8), List.of())).when(emailBoxService)
                                                                                    .readMessagePartAndAuthors(eq(USER), any(), anyString(), anyLong());
    assertEquals(CalendarInvitationService.UNREADABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.getInvitation(EMAIL_ID, USER)).getMessage());

    email.getContent().setAttachments(List.of(attachment("application/pdf", "agenda.pdf", "2")));
    assertThrows(ObjectNotFoundException.class, () -> service.getInvitation(EMAIL_ID, USER));
  }

  /**
   * Without the iCalendar library on the server (no agenda add-on, or an incompatible
   * one), an invitation is not shown, and the mail reads as before.
   *
   * @throws Exception never
   */
  @Test
  void withoutTheLibraryNoInvitationIsShown() throws Exception {
    try (MockedStatic<CalendarInvitationUtils> library = mockStatic(CalendarInvitationUtils.class)) {
      library.when(() -> CalendarInvitationUtils.parseInvitation(any(), any(), anyInt()))
             .thenThrow(new NoClassDefFoundError("net/fortuna/ical4j/data/CalendarBuilder"));
      for (int read = 0; read < 2; read++) {
        assertEquals(CalendarInvitationService.UNSUPPORTED,
                     assertThrows(IllegalArgumentException.class, () -> service.getInvitation(EMAIL_ID, USER)).getMessage());
      }
    }
  }

  /**
   * An event this deployment's Agenda mailed is an eXo meeting: labelled, linked to in
   * Agenda by the link rebuilt from the portal's own domain, and never answered from the
   * mail -- not even when its method asks for an answer.
   *
   * @throws Exception never
   */
  @Test
  void thisDeploymentsAgendaEventIsAnsweredInAgenda() throws Exception {
    try (MockedStatic<CommonsUtils> portal = mockStatic(CommonsUtils.class)) {
      portal.when(CommonsUtils::getCurrentDomain).thenReturn("https://exo.example.test");
      for (String fixture : List.of("agenda-own-publish.ics", "agenda-own-request.ics")) {
        givenTheCalendarPart(fixture);
        CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);
        assertTrue(invitation.isExoMeeting(), fixture);
        assertEquals("https://exo.example.test/portal/dw/agenda?eventId=42", invitation.getAgendaUrl());
        assertFalse(invitation.isAnswerable(), fixture);
        assertNull(invitation.getAnswerRefusal());
      }
      assertEquals(CalendarInvitationService.NOT_ANSWERABLE,
                   assertThrows(IllegalArgumentException.class,
                                () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
      verifyNothingSent();
    }
  }

  /**
   * A calendar server's answer about a CalDAV copy of this deployment's event -- a random
   * UID, the event's link -- is the answer of an eXo meeting: linked to in Agenda, and
   * never answered; the CalDAV copy itself, sent as a REQUEST, is never answered from the
   * mail either. The same copy with a link on another deployment is ordinary.
   *
   * @throws Exception never
   */
  @Test
  void aCopyOfThisDeploymentsEventIsAnEXoMeetingByItsLink() throws Exception {
    try (MockedStatic<CommonsUtils> portal = mockStatic(CommonsUtils.class)) {
      portal.when(CommonsUtils::getCurrentDomain).thenReturn("http://localhost:8080");
      givenTheCalendarPart("bluemind-reply-accepted.ics");
      CalendarInvitation reply = service.getInvitation(EMAIL_ID, USER);
      assertTrue(reply.isExoMeeting());
      assertEquals("http://localhost:8080/portal/dw/agenda?eventId=168", reply.getAgendaUrl());
      assertEquals("ACCEPTED", reply.getRespondent().getPartStat());
      assertFalse(reply.isAnswerable());

      givenTheCalendarPart("caldav-copy-request.ics");
      CalendarInvitation copy = service.getInvitation(EMAIL_ID, USER);
      assertTrue(copy.isExoMeeting());
      assertFalse(copy.isAnswerable());
      assertEquals(CalendarInvitationService.NOT_ANSWERABLE,
                   assertThrows(IllegalArgumentException.class,
                                () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());

      givenTheCalendarPart("caldav-foreign-request.ics");
      CalendarInvitation foreign = service.getInvitation(EMAIL_ID, USER);
      assertFalse(foreign.isExoMeeting());
      assertNull(foreign.getAgendaUrl());
      assertTrue(foreign.isAnswerable());
      verifyNothingSent();
    }
  }

  /**
   * A REPLY, a COUNTER, a REFRESH and a DECLINECOUNTER are answers, never answered back.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerIsNeverAnswered() throws Exception {
    for (String fixture : List.of("reply-no-name.ics", "counter.ics", "counter-two-attendees.ics", "refresh.ics", "declinecounter.ics")) {
      givenTheCalendarPart(fixture);
      CalendarInvitation answer = service.getInvitation(EMAIL_ID, USER);
      assertFalse(answer.isAnswerable(), fixture);
      assertEquals(CalendarInvitationService.NOT_ANSWERABLE,
                   assertThrows(IllegalArgumentException.class,
                                () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage(),
                   fixture);
    }
    verifyNothingSent();
  }

  /**
   * An answer is never read as the reader's own answer: a COUNTER that lists the reader
   * -- its organiser -- as an accepting attendee, from a sender it does not name, says
   * nothing of the reader having accepted, and an answer remembered for the event is not
   * shown on it either.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerIsNeverTheReadersOwnAnswer() throws Exception {
    givenTheCalendarPart("counter-organizer-listed.ics");
    email.setSender(new EmailSender("Alias", "m.alias@acme.com", null, null));
    lenient().when(settingService.get(any(), any(), anyString()))
             .thenAnswer(invocation -> SettingValue.create("{\"answer\":\"ACCEPTED\",\"sequence\":9,\"answeredAt\":1}"));

    CalendarInvitation counter = service.getInvitation(EMAIL_ID, USER);

    assertEquals("COUNTER", counter.getMethod());
    assertNull(counter.getRespondent(), "the sender is not among the attendees");
    assertNull(counter.getAnswer());
    assertFalse(counter.isAnswerable());
  }

  /**
   * A COUNTER listing every attendee is credited to the one who sent the mail, never to
   * whoever is listed first; to nobody when the sender is not among them.
   *
   * @throws Exception never
   */
  @Test
  void aCounterIsCreditedToItsSender() throws Exception {
    givenTheCalendarPart("counter-two-attendees.ics");
    email.setSender(new EmailSender("Meyer", "MEYER@acme.com", null, null));
    assertEquals("meyer@acme.com", service.getInvitation(EMAIL_ID, USER).getRespondent().getAddress());

    email.setSender(new EmailSender("Somebody", "somebody@partner.example", null, null));
    assertNull(service.getInvitation(EMAIL_ID, USER).getRespondent());
  }

  /**
   * A COUNTER with no From names no proposer, whatever its Sender: the proposer is the
   * attendee the From the server reads names, never the stored sender, which a row
   * cached by an earlier sync holds as the Sender of such a mail.
   *
   * @throws Exception never
   */
  @Test
  void aCounterWithNoFromNamesNoProposer() throws Exception {
    givenTheCalendarPart("counter-two-attendees.ics");

    // A stored sender that is the Sender of a mail with no From, an attendee's address.
    email.setSender(new EmailSender("Meyer", "meyer@acme.com", null, null));
    authors = List.of();
    assertNull(service.getInvitation(EMAIL_ID, USER).getRespondent(), "no From, no proposer");

    // The From the server reads decides, not the stored sender.
    email.setSender(new EmailSender("Somebody", "somebody@partner.example", null, null));
    authors = List.of("MEYER@acme.com");
    assertEquals("meyer@acme.com", service.getInvitation(EMAIL_ID, USER).getRespondent().getAddress());
  }

  /**
   * A look-alike of an attendee's address is nobody's proposal: {@code İ} is not an
   * {@code i}, so {@code alİce@acme.com} is not {@code alice@acme.com}, which a
   * case-insensitive comparison of the whole address would take it for.
   *
   * @throws Exception never
   */
  @Test
  void aLookAlikeOfAnAttendeeIsNotTheProposer() throws Exception {
    givenTheCalendarPart("counter-two-attendees.ics");
    authors = List.of("al\u0130ce@acme.com");
    assertNull(service.getInvitation(EMAIL_ID, USER).getRespondent());

    authors = List.of("ALICE@acme.com");
    assertEquals("alice@acme.com", service.getInvitation(EMAIL_ID, USER).getRespondent().getAddress(), "ASCII case still does not count");
  }

  /**
   * The Kelvin sign ({@code U+212A}) lower-cases to an ASCII {@code k}, so a comparison
   * that lower-cases the whole address takes {@code kelly@acme.com} written with it for
   * {@code kelly@acme.com}: it is not the attendee, and the ASCII {@code Kelly@acme.com}
   * still is.
   *
   * @throws Exception never
   */
  @Test
  void aKelvinSignLookAlikeOfAnAttendeeIsNotTheProposer() throws Exception {
    givenTheCalendarPartText(fixtureText("counter-two-attendees.ics").replace("alice@acme.com", "kelly@acme.com"));
    authors = List.of("\u212Aelly@acme.com");
    assertNull(service.getInvitation(EMAIL_ID, USER).getRespondent());

    authors = List.of("Kelly@acme.com");
    assertEquals("kelly@acme.com", service.getInvitation(EMAIL_ID, USER).getRespondent().getAddress(), "ASCII case still does not count");
  }

  /**
   * Another eXo's event, this deployment's UID with a link elsewhere, and an event with
   * no link are ordinary invitations: never linked to this portal's Agenda, answered by
   * mail as any other.
   *
   * @throws Exception never
   */
  @Test
  void anotherDeploymentsOrAForgedAgendaEventIsAnOrdinaryInvitation() throws Exception {
    try (MockedStatic<CommonsUtils> portal = mockStatic(CommonsUtils.class)) {
      portal.when(CommonsUtils::getCurrentDomain).thenReturn("https://exo.example.test");
      for (String fixture : List.of("agenda-foreign-request.ics", "agenda-forged-request.ics", "agenda-no-url-request.ics")) {
        givenTheCalendarPart(fixture);
        CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);
        assertFalse(invitation.isExoMeeting(), fixture);
        assertNull(invitation.getAgendaUrl(), fixture);
        assertTrue(invitation.isAnswerable(), fixture);
      }
    }
  }

  /**
   * The cap is the administrator's, a value that is not a positive number is the
   * default, and an absurd one is bounded.
   */
  @Test
  void theCapIsConfigurable() {
    assertEquals(CalendarInvitationService.DEFAULT_MAX_BYTES, CalendarInvitationService.maxBytes());
    System.setProperty(CalendarInvitationService.MAX_BYTES_PROPERTY, "1024");
    assertEquals(1024, CalendarInvitationService.maxBytes());
    System.setProperty(CalendarInvitationService.MAX_BYTES_PROPERTY, "-1");
    assertEquals(CalendarInvitationService.DEFAULT_MAX_BYTES, CalendarInvitationService.maxBytes());
    System.setProperty(CalendarInvitationService.MAX_BYTES_PROPERTY, "lots");
    assertEquals(CalendarInvitationService.DEFAULT_MAX_BYTES, CalendarInvitationService.maxBytes());
    System.setProperty(CalendarInvitationService.MAX_BYTES_PROPERTY, String.valueOf(Long.MAX_VALUE));
    assertEquals(CalendarInvitationService.MAX_CAP, CalendarInvitationService.maxBytes(), "bounded, so twice it cannot overflow");
  }

  /**
   * Accept sends the REPLY from the user's own mailbox to the organiser alone, as iMIP
   * says -- "Accepted: {title}", tied to the invitation, a text for a person and the
   * REPLY as text/calendar; method=REPLY -- then remembers the answer with the event's
   * sequence.
   *
   * @throws Exception never
   */
  @Test
  void acceptingSendsTheReplyToTheOrganiserAndRemembersIt() throws Exception {
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();

    CalendarInvitation invitation = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(InvitationAnswer.ACCEPTED, invitation.getAnswer());
    verify(emailBoxService).transmitAsUser(eq(USER), any(EmailBoxService.OutgoingMessageFactory.class));
    verify(emailBoxService, never()).transmitFromSharedMailbox(anyString(), anyLong(), any(), any());
    MimeMessage reply = factories.get(0).build(session(), new InternetAddress(ME, "Test User"));
    assertEquals(1, reply.getRecipients(Message.RecipientType.TO).length);
    assertEquals("olivia@partner.example", ((InternetAddress) reply.getRecipients(Message.RecipientType.TO)[0]).getAddress());
    assertNull(reply.getRecipients(Message.RecipientType.CC));
    assertEquals("Accepted: Weekly <b>sync</b>", reply.getSubject());
    assertEquals("<invite@partner.example>", reply.getHeader("In-Reply-To")[0]);
    assertEquals(ME, ((InternetAddress) reply.getFrom()[0]).getAddress());
    reply.saveChanges();
    assertTrue(reply.getMessageID().endsWith("@acme.com>"), "the domain it is from, not this server's host");
    Multipart alternative = (Multipart) reply.getContent();
    assertTrue(alternative.getContentType().startsWith("multipart/alternative"));
    assertTrue(((String) alternative.getBodyPart(0).getContent()).startsWith("Test User has accepted this invitation"));
    BodyPart calendar = alternative.getBodyPart(1);
    assertTrue(calendar.isMimeType("text/calendar"));
    assertTrue(calendar.getContentType().contains("method=REPLY"));
    String ics = text(calendar);
    assertTrue(ics.contains("METHOD:REPLY"));
    assertTrue(ics.contains("UID:weekly-sync@google.com"));
    assertTrue(ics.contains("SEQUENCE:2"));
    assertTrue(ics.contains("PARTSTAT=ACCEPTED"));
    assertTrue(ics.contains("mailto:" + ME));
    assertFalse(ics.contains("SENT-BY"));

    ArgumentCaptor<SettingValue<?>> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null)),
                               stored.capture());
    assertTrue(stored.getValue().getValue().toString().contains("\"answer\":\"ACCEPTED\""));
    assertTrue(stored.getValue().getValue().toString().contains("\"sequence\":2"));
    assertNull(invitation.getLanding(), "no add-on holds a calendar for the user");
  }

  /**
   * Once the answer left from the user's own mailbox, the event is handed to the add-on
   * holding their calendar: the user, their mailbox address, what the reader read of
   * the event, the answer and the part as received; what became of it is told back.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerFromTheUsersOwnMailboxLandsInTheirCalendar() throws Exception {
    captureTransmissions();
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");

    CalendarInvitation invitation = service.respond(EMAIL_ID, USER, InvitationAnswer.TENTATIVE);

    assertEquals(CalendarLanding.LANDED, invitation.getLanding());
    assertEquals("/portal/dw/agenda?eventId=77", invitation.getLandingLink());
    assertEquals(USER, landing.getValue().username());
    assertEquals(ME, landing.getValue().attendeeAddress());
    assertEquals("REQUEST", landing.getValue().method());
    assertEquals("weekly-sync@google.com", landing.getValue().uid());
    assertNull(landing.getValue().recurrenceId());
    assertEquals(2, landing.getValue().sequence());
    assertEquals(InvitationAnswer.TENTATIVE, landing.getValue().answer());
    assertTrue(landing.getValue().icalendar().startsWith("BEGIN:VCALENDAR"), "the part as received");
    assertTrue(landing.getValue().icalendar().contains("UID:weekly-sync@google.com"));

    givenTheLanding(landing, CalendarLanding.FAILED, null);
    assertEquals(CalendarLanding.FAILED, service.respond(EMAIL_ID, USER, InvitationAnswer.TENTATIVE).getLanding());

    // A decline the add-on landed nothing for: the reply offers nothing to add.
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    doAnswer(call -> null).when(invitationLandingService).land(any(), any());
    CalendarInvitation declined = service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED);
    assertNull(declined.getLanding());
    assertFalse(declined.isLandable(), "nothing to add after a decline");
    assertTrue(service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED).isLandable(), "an acceptance keeps the offer");

    // The mirror path: a decline remembered, then an acceptance whose landing
    // failed — the offer is back, as a later read would say.
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"DECLINED\",\"sequence\":2,\"answeredAt\":1}"));
    assertFalse(service.getInvitation(EMAIL_ID, USER).isLandable());
    givenTheLanding(landing, CalendarLanding.FAILED, null);
    CalendarInvitation accepted = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(CalendarLanding.FAILED, accepted.getLanding());
    assertTrue(accepted.isLandable(), "the offer is back after an acceptance");
  }

  /**
   * The reader offers the calendar when an add-on holds one for the user -- adding an
   * invitation, removing a cancelled event -- from the user's own mailbox only.
   *
   * @throws Exception never
   */
  @Test
  void theCalendarIsOfferedWhenAnAddonHoldsOneForTheUser() throws Exception {
    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isLandable(), "nobody holds a calendar");
    assertFalse(invitation.isRemovable());

    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertTrue(invitation.isLandable());
    assertFalse(invitation.isRemovable());

    givenTheCalendarPart("allday-cancel.ics");
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isLandable(), "a cancelled event is not added");
    assertTrue(invitation.isRemovable());

    // One of this deployment's own Agenda events, recognised by its link: it lives
    // in Agenda already, so nothing is offered and the add-on is never reached,
    // whatever the method. (The add-on's own recognition, by UID, is pinned in
    // caldav's CaldavInvitationLandingServiceTest.)
    try (MockedStatic<CommonsUtils> portal = mockStatic(CommonsUtils.class)) {
      portal.when(CommonsUtils::getCurrentDomain).thenReturn("https://exo.example.test");
      for (String fixture : List.of("agenda-own-publish.ics", "agenda-own-request.ics")) {
        givenTheCalendarPart(fixture);
        invitation = service.getInvitation(EMAIL_ID, USER);
        assertTrue(invitation.isExoMeeting(), fixture);
        assertFalse(invitation.isLandable(), fixture + ": in Agenda already");
        assertFalse(invitation.isRemovable(), fixture);
        assertEquals(CalendarInvitationService.NOT_LANDABLE,
                     assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage(),
                     fixture);
      }
    }
    verify(invitationLandingService, never()).land(any(), any());

    // An attendee's REPLY, a COUNTER: they speak to an organiser, not to a calendar.
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("METHOD:REQUEST", "METHOD:REPLY"));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isLandable(), "a REPLY is not added");
    assertFalse(invitation.isRemovable());
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("METHOD:REQUEST", "METHOD:PUBLISH"));
    assertTrue(service.getInvitation(EMAIL_ID, USER).isLandable(), "a published event is");

    givenTheCalendarPart("google-weekly-request.ics");
    givenASharedMailbox();
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isLandable(), "the owner's event");
    assertFalse(invitation.isRemovable());
  }

  /**
   * An invitation the user's calendar holds already -- answered on their phone -- is
   * shown as held, with the answer the calendar holds as the current one, its link,
   * and nothing to add (EXO-90873). The add-on is asked about the user, their mailbox
   * address and the event the mail is about.
   *
   * @throws Exception never
   */
  @Test
  void anInvitationTheCalendarHoldsIsShownAsHeldWithItsAnswer() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    ArgumentCaptor<InvitationProbe> probe = ArgumentCaptor.forClass(InvitationProbe.class);
    when(invitationLandingService.lookUpHeld(probe.capture())).thenReturn(heldCopy(new HeldInvitation(77L,
                                                                                       "/portal/dw/agenda?eventId=77",
                                                                                       InvitationAnswer.TENTATIVE,
                                                                                       2)));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertEquals(new InvitationProbe(USER, ME, "weekly-sync@google.com", null, "olivia@partner.example"), probe.getValue());
    assertTrue(invitation.isHeld());
    assertEquals(InvitationAnswer.TENTATIVE, invitation.getHeldResponse());
    assertEquals("/portal/dw/agenda?eventId=77", invitation.getHeldLink());
    assertFalse(invitation.isNewerRevision());
    assertEquals(InvitationAnswer.TENTATIVE, invitation.getAnswer(), "the calendar's answer is the current one");
    assertTrue(invitation.isAnswerable(), "the answer may still be changed");
    assertFalse(invitation.isLandable(), "nothing to add");

    // An answer remembered from here is older than what the calendar says now.
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"ACCEPTED\",\"sequence\":2,\"answeredAt\":1}"));
    assertEquals(InvitationAnswer.TENTATIVE, service.getInvitation(EMAIL_ID, USER).getAnswer());

    // A copy that says no answer leaves the one known so far, and still nothing to add.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, null, null, 5)));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertTrue(invitation.isHeld());
    assertEquals(InvitationAnswer.ACCEPTED, invitation.getAnswer());
    assertFalse(invitation.isNewerRevision(), "the mail is older than the held copy");
    assertFalse(invitation.isLandable());

    // Nothing held, or nothing said in time: the card as it was.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(null));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isHeld());
    assertTrue(invitation.isLandable());
  }

  /**
   * The organiser's newer revision of an event the calendar holds is offered as an
   * update: the held answer is for an older revision, so it is not the current one.
   *
   * @throws Exception never
   */
  @Test
  void aNewerRevisionOfAHeldEventIsOfferedAsAnUpdate() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.DECLINED, 1)));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertTrue(invitation.isHeld());
    assertTrue(invitation.isNewerRevision());
    assertEquals(InvitationAnswer.DECLINED, invitation.getHeldResponse());
    assertNull(invitation.getAnswer(), "an answer to an older revision is not this one's");
    assertTrue(invitation.isLandable(), "the update is offered");

    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");
    assertEquals(CalendarLanding.LANDED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    assertEquals(2, landing.getValue().sequence());

    // The same revision, declined: held, declined, nothing to add.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, null, InvitationAnswer.DECLINED, 2)));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertEquals(InvitationAnswer.DECLINED, invitation.getAnswer());
    assertFalse(invitation.isLandable());
  }

  /**
   * The organiser's update of a held event, and the organiser's cancellation, sent by
   * somebody else -- an attendee who knows the UID and writes the organiser's address
   * on the ORGANIZER line -- are shown as not from the organiser: no update and no
   * removal is offered, adding or removing it is refused, and an answer to it leaves
   * for the organiser without landing anything.
   *
   * @throws Exception never
   */
  @Test
  void anUpdateOrACancellationNotFromItsOrganiserIsNeitherOfferedNorLanded() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 1)));
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();

    CalendarInvitation update = service.getInvitation(EMAIL_ID, USER);

    assertTrue(update.isHeld());
    assertTrue(update.isOrganizerUnverified());
    assertFalse(update.isNewerRevision(), "a higher SEQUENCE from anybody else is no revision");
    assertFalse(update.isLandable(), "no update is offered");
    assertEquals(InvitationAnswer.ACCEPTED, update.getAnswer(), "the calendar's answer stands");
    assertTrue(update.isAnswerable(), "the invitation is still answered, to its organiser");
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED);
    assertEquals(1, factories.size(), "the answer leaves");
    assertEquals(CalendarLanding.REFUSED, answered.getLanding());
    assertFalse(answered.isLandable());

    givenTheCalendarPart("allday-cancel.ics");
    CalendarInvitation cancellation = service.getInvitation(EMAIL_ID, USER);
    assertTrue(cancellation.isOrganizerUnverified());
    assertFalse(cancellation.isRemovable(), "no removal is offered");
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * An update or a cancellation is the organiser's when the mail's From is the
   * ORGANIZER's address alone, compared on the bare address, case aside: it is offered,
   * and landed with the verdict, so the add-on may change its copy.
   *
   * @throws Exception never
   */
  @Test
  void anUpdateOrACancellationFromItsOrganiserIsLanded() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 1)));
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.UPDATED, "/portal/dw/agenda?eventId=77");

    // The From the server read is the organiser's, in another case.
    authors = List.of("Olivia@Partner.Example");
    CalendarInvitation update = service.getInvitation(EMAIL_ID, USER);
    assertFalse(update.isOrganizerUnverified());
    assertTrue(update.isNewerRevision());
    assertTrue(update.isLandable());
    assertEquals(CalendarLanding.UPDATED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    assertTrue(landing.getValue().fromOrganizer(), "the verdict travels with the landing");

    // The From the server read is hers, whatever the sync stored.
    email.setSender(new EmailSender("Calendar", "calendar-notification@google.com", null, null));
    authors = List.of("OLIVIA@partner.example");
    givenTheCalendarPart("allday-cancel.ics");
    givenTheLanding(landing, CalendarLanding.REMOVED, null);
    assertTrue(service.getInvitation(EMAIL_ID, USER).isRemovable());
    assertEquals(CalendarLanding.REMOVED, service.removeFromCalendar(EMAIL_ID, USER).getLanding());
    assertEquals("CANCEL", landing.getValue().method());
    assertTrue(landing.getValue().fromOrganizer());

    // A From naming her beside another address is not hers alone.
    authors = List.of("olivia@partner.example", "mallory@elsewhere.example");
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
  }

  /**
   * Neither a Sender naming the organiser behind an outside From, nor an ORGANIZER
   * whose SENT-BY names the sender, makes a mail the organiser's: SENT-BY is read from
   * the object the check verifies, and the Sender is not what DMARC authenticates.
   * Both are refused, and so is a first invitation from such a mail.
   *
   * @throws Exception never
   */
  @Test
  void aSenderOrASentByNamingTheSenderIsNotTheOrganiser() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", null, 1)));
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);

    // A Sender naming the organiser behind an outside From: the server reads the From.
    email.setSender(new EmailSender("Mallory", "mallory@elsewhere.example", null, null));
    authors = EmailBoxService.authorsOf(senderNamingTheOrganiser());
    assertEquals(List.of("mallory@elsewhere.example"), authors);
    CalendarInvitation update = service.getInvitation(EMAIL_ID, USER);
    assertTrue(update.isOrganizerUnverified());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    // An ORGANIZER whose SENT-BY names the sender itself.
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("ORGANIZER;CN=Olivia Organizer:mailto:olivia@partner.example",
                                                                               "ORGANIZER;SENT-BY=\"mailto:mallory@elsewhere.example\";CN=Olivia Organizer:mailto:olivia@partner.example"));
    assertTrue(service.getInvitation(EMAIL_ID, USER).isOrganizerUnverified());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    givenTheCalendarPartText(fixtureText("allday-cancel.ics").replace("ORGANIZER:mailto:olivia@partner.example",
                                                                       "ORGANIZER;SENT-BY=\"mailto:mallory@elsewhere.example\":mailto:olivia@partner.example"));
    assertFalse(service.getInvitation(EMAIL_ID, USER).isRemovable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());

    // A first invitation from such a mail is refused too.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(HeldLookup.answered(null));
    givenTheCalendarPart("google-weekly-request.ics");
    assertTrue(service.getInvitation(EMAIL_ID, USER).isOrganizerUnverified());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());

    // The same invitation from her own address is added, carrying the verdict.
    authors = List.of("olivia@partner.example");
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");
    assertEquals(CalendarLanding.LANDED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    assertTrue(landing.getValue().fromOrganizer());
  }

  /**
   * A mail with no From is nobody's, whatever its Sender: jakarta.mail's getFrom() answers
   * the Sender there, and the sync stored it as the From, so neither the server read nor
   * the stored From may stand for one. The update and the cancellation are refused.
   *
   * @throws Exception never
   */
  @Test
  void aMailWithNoFromIsNotTheOrganisersWhateverItsSender() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 1)));
    MimeMessage message = new MimeMessage((jakarta.mail.Session) null);
    message.setSender(new InternetAddress("olivia@partner.example"));
    email.setSender(new EmailSender("Olivia", ((InternetAddress) message.getFrom()[0]).getAddress(), null, null));
    authors = EmailBoxService.authorsOf(message);
    assertEquals(List.of(), authors);

    CalendarInvitation update = service.getInvitation(EMAIL_ID, USER);
    assertTrue(update.isOrganizerUnverified());
    assertFalse(update.isLandable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    givenTheCalendarPart("allday-cancel.ics");
    assertFalse(service.getInvitation(EMAIL_ID, USER).isRemovable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * A From that matches the ORGANIZER only once lower-cased beyond ASCII is not the
   * organiser's: the Kelvin sign is not {@code k}, nor {@code İ} an {@code i}. ASCII
   * case still does not count.
   *
   * @throws Exception never
   */
  @Test
  void aFromMatchingTheOrganiserOnlyBeyondAsciiCaseIsNotHers() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 1)));
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("mailto:olivia@partner.example", "mailto:kate@partner.example"));

    authors = List.of("\u212Aate@partner.example");
    assertTrue(service.getInvitation(EMAIL_ID, USER).isOrganizerUnverified(), "the Kelvin sign is not k");
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    authors = List.of("KATE@partner.example");
    assertFalse(service.getInvitation(EMAIL_ID, USER).isOrganizerUnverified(), "ASCII case aside");

    givenTheCalendarPart("allday-cancel.ics");
    authors = List.of("ol\u0130via@partner.example");
    assertFalse(service.getInvitation(EMAIL_ID, USER).isRemovable(), "İ is not i");
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * A message whose From is an outsider and whose Sender header names the organiser.
   *
   * @return the message
   * @throws Exception never
   */
  private static MimeMessage senderNamingTheOrganiser() throws Exception {
    MimeMessage message = new MimeMessage((jakarta.mail.Session) null);
    message.setFrom(new InternetAddress("mallory@elsewhere.example"));
    message.setSender(new InternetAddress("olivia@partner.example"));
    return message;
  }

  /**
   * A first invitation is added from its organiser's mail only, whether the calendar
   * said it holds nothing for the event or could not say in time. The card says it is
   * not from its organiser and offers no addition, adding it is refused, and an answer
   * to it leaves for the organiser without landing anything.
   *
   * @throws Exception never
   */
  @Test
  void aFirstInvitationIsAddedOnlyFromItsOrganiser() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    email.setSender(new EmailSender("Relay", "relay@lists.partner.example", null, null));

    // The calendar said it holds nothing for the event.
    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isHeld());
    assertTrue(invitation.isOrganizerUnverified());
    assertFalse(invitation.isLandable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    // It could not say in time.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(HeldLookup.unanswered());
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertTrue(invitation.isOrganizerUnverified());
    assertFalse(invitation.isLandable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    // The invitation is still answered, to its organiser, and nothing is landed.
    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(1, factories.size(), "the answer leaves for the organiser");
    assertEquals(CalendarLanding.REFUSED, answered.getLanding());
    verify(invitationLandingService, never()).land(any(), any());

    // The organiser's own mail is added, carrying the verdict.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(HeldLookup.answered(null));
    email.setSender(new EmailSender("Olivia", "olivia@partner.example", null, null));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertFalse(invitation.isOrganizerUnverified());
    assertTrue(invitation.isLandable(), "the organiser's own mail is offered as before");
    assertEquals(CalendarLanding.LANDED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    verify(invitationLandingService).land(any(), any());
    assertTrue(landing.getValue().fromOrganizer());
  }

  /**
   * A copy naming the organiser but not sent by them is neither offered nor added while
   * the calendar holds nothing for the event; the organiser's own mail then is.
   *
   * @throws Exception never
   */
  @Test
  void aCopyNotFromItsOrganiserIsNotAddedWhateverItsSequenceOrDate() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");
    String request = fixtureText("google-weekly-request.ics");
    givenTheCalendarPartText(request.replace("SEQUENCE:2", "SEQUENCE:99").replace("20261005T100000", "20261006T100000"));
    email.setSender(new EmailSender("Bob", "bob@partner.example", null, null));

    CalendarInvitation copy = service.getInvitation(EMAIL_ID, USER);

    assertEquals(99, copy.getSequence());
    assertTrue(copy.isOrganizerUnverified());
    assertFalse(copy.isLandable());
    assertEquals(CalendarInvitationService.UNVERIFIED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());

    givenTheCalendarPartText(request.replace("SEQUENCE:2", "SEQUENCE:1"));
    email.setSender(new EmailSender("Olivia", "OLIVIA@partner.example", null, null));
    assertTrue(service.getInvitation(EMAIL_ID, USER).isLandable());
    assertEquals(CalendarLanding.LANDED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    assertEquals(1, landing.getValue().sequence());
    assertTrue(landing.getValue().fromOrganizer());
  }

  /**
   * A published event naming no organiser has none to compare the sender with: it is
   * added whoever sent it, as before.
   *
   * @throws Exception never
   */
  @Test
  void aPublishedEventNamingNoOrganiserIsAddedWhoeverSentIt() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("METHOD:REQUEST", "METHOD:PUBLISH")
                                                                     .replace("ORGANIZER;CN=Olivia Organizer:mailto:olivia@partner.example\r\n", "")
                                                                     .replace("ORGANIZER;CN=Olivia Organizer:mailto:olivia@partner.example\n", ""));
    email.setSender(new EmailSender("Relay", "relay@lists.partner.example", null, null));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertNull(invitation.getOrganizer());
    assertFalse(invitation.isOrganizerUnverified());
    assertTrue(invitation.isLandable());
    assertEquals(CalendarLanding.LANDED, service.addToCalendar(EMAIL_ID, USER).getLanding());
    assertFalse(landing.getValue().fromOrganizer(), "nobody to be the organiser");
  }

  /**
   * A mail not from its organiser, about an event the calendar holds at this very
   * revision, is not told as an addition it never was: the card says the event is in
   * the calendar, as it did.
   *
   * @throws Exception never
   */
  @Test
  void aMailNotFromItsOrganiserAboutTheRevisionTheCalendarHoldsIsJustHeld() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 2)));
    email.setSender(new EmailSender("Relay", "relay@lists.partner.example", null, null));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertTrue(invitation.isHeld());
    assertFalse(invitation.isOrganizerUnverified());
    assertFalse(invitation.isNewerRevision());
    assertFalse(invitation.isLandable());
  }

  /**
   * Whether a mail not from its organiser may be landed while the calendar could not
   * say in time whether it holds a copy is decided on the message, never on the answer
   * the user gave: after a decline from here, an acceptance is sent to the organiser
   * and its landing is still refused.
   *
   * @throws Exception never
   */
  @Test
  void aDeclineFromHereNeverLetsALaterAnswerLandAMailNotFromItsOrganiser() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(HeldLookup.unanswered());
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    List<SettingValue<?>> remembered = new ArrayList<>();
    doAnswer(call -> remembered.add(call.getArgument(3))).when(settingService)
                                                         .set(eq(Context.USER.id(USER)), eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE), eq(key), any());
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> remembered.isEmpty() ? null : remembered.get(remembered.size() - 1));
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));

    assertEquals(CalendarLanding.REFUSED, service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED).getLanding());
    CalendarInvitation accepted = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(2, factories.size(), "both answers left for the organiser");
    assertTrue(accepted.isOrganizerUnverified());
    assertEquals(CalendarLanding.REFUSED, accepted.getLanding());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * The calendar's add-on could not say it holds a calendar for the user when the mail
   * was read, so the reader never asked what it holds: an answer to a mail naming an
   * organiser and not from them still leaves for the organiser, but nothing is handed to
   * the calendar and the card offers no addition, even when the calendar can be asked
   * again by then.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerToAMailNotFromItsOrganiserLandsNothingWhenTheCalendarWasNotAskedAtRead() throws Exception {
    // false when the mail is read, true by the time the answer lands
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(false, true);
    // What the calendar would say now is not what the reader was told: not asked.
    lenient().when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.DECLINED, 2)));
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));

    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(1, factories.size(), "the answer leaves for the organiser");
    assertEquals(InvitationAnswer.ACCEPTED, answered.getAnswer());
    assertEquals(CalendarLanding.REFUSED, answered.getLanding());
    assertFalse(answered.isLandable(), "no addition is offered for a mail not from its organiser");
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * The calendar held the event when the mail was read and does not any more when the
   * answer lands: the answer leaves for the organiser, and a mail not from them creates
   * no copy.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerToAMailNotFromItsOrganiserLandsNothingOnceTheCopyIsGone() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.DECLINED, 2)),
                                                                HeldLookup.answered(null));
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));

    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertTrue(answered.isHeld(), "the card was told the calendar held it");
    assertEquals(1, factories.size(), "the answer leaves for the organiser");
    assertEquals(CalendarLanding.REFUSED, answered.getLanding());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * A user whose calendar no add-on holds has nothing to refuse: the answer to a mail
   * not from its organiser leaves for the organiser, nothing is handed over and the
   * card is told nothing of a landing, as before.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerToAMailNotFromItsOrganiserSaysNothingOfALandingWhenNoAddonHoldsACalendar() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(false);
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));

    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(1, factories.size(), "the answer leaves for the organiser");
    assertEquals(InvitationAnswer.ACCEPTED, answered.getAnswer());
    assertNull(answered.getLanding(), "nothing was refused: there was no calendar to land in");
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * An answer to a mail not from its organiser, about an event the calendar holds, still
   * carries the answer to that copy: it is handed over as not from the organiser, which
   * lets the add-on record the answer and nothing else.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerToAMailNotFromItsOrganiserIsLandedOnTheCopyTheCalendarHolds() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.DECLINED, 2)));
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.UPDATED, "/portal/dw/agenda?eventId=77");
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    email.setSender(new EmailSender("Mallory", "mallory@partner.example", null, null));

    CalendarInvitation answered = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(1, factories.size());
    assertEquals(CalendarLanding.UPDATED, answered.getLanding());
    verify(invitationLandingService).land(any(), any());
    assertEquals(InvitationAnswer.ACCEPTED, landing.getValue().answer());
    assertFalse(landing.getValue().fromOrganizer(), "the add-on records the answer, it changes nothing else");
  }

  /**
   * "Add to my calendar" clicked on a card shown before the event was answered
   * elsewhere: the calendar holds it now, so nothing is handed over and the card is
   * told it is already there, with its link.
   *
   * @throws Exception never
   */
  @Test
  void addingAnEventTheCalendarHoldsTellsItIsThere() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 2)));

    CalendarInvitation invitation = service.addToCalendar(EMAIL_ID, USER);

    assertEquals(CalendarLanding.ALREADY_HELD, invitation.getLanding());
    assertEquals("/portal/dw/agenda?eventId=77", invitation.getLandingLink());
    verify(invitationLandingService, never()).land(any(), any());
    verifyNothingSent();
  }

  /**
   * The calendar is asked only about what could be added to it: never for a shared
   * mailbox's message, a cancellation, somebody's answer, one of this deployment's own
   * meetings, without a calendar -- nor on a removal.
   *
   * @throws Exception never
   */
  @Test
  void theCalendarIsAskedOnlyAboutWhatCouldBeAdded() throws Exception {
    service.getInvitation(EMAIL_ID, USER);
    verify(invitationLandingService, never()).lookUpHeld(any());

    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    givenTheCalendarPart("allday-cancel.ics");
    assertTrue(service.getInvitation(EMAIL_ID, USER).isRemovable());
    service.removeFromCalendar(EMAIL_ID, USER);
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("METHOD:REQUEST", "METHOD:REPLY"));
    service.getInvitation(EMAIL_ID, USER);
    try (MockedStatic<CommonsUtils> portal = mockStatic(CommonsUtils.class)) {
      portal.when(CommonsUtils::getCurrentDomain).thenReturn("https://exo.example.test");
      givenTheCalendarPart("agenda-own-request.ics");
      assertTrue(service.getInvitation(EMAIL_ID, USER).isExoMeeting());
    }
    verify(invitationLandingService, never()).lookUpHeld(any());

    givenTheCalendarPart("google-weekly-request.ics");
    service.getInvitation(EMAIL_ID, USER);
    verify(invitationLandingService).lookUpHeld(any());

    givenASharedMailbox();
    assertFalse(service.getInvitation(EMAIL_ID, USER).isHeld());
    verify(invitationLandingService).lookUpHeld(any());
  }

  /**
   * A published event naming no organiser is held as it was added: a higher SEQUENCE
   * is no update anybody may make, so nothing is offered (the add-ons refuse it).
   *
   * @throws Exception never
   */
  @Test
  void aPublishedEventWithoutOrganiserIsNoNewerRevision() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("METHOD:REQUEST", "METHOD:PUBLISH")
                                                                     .replace("ORGANIZER;CN=Olivia Organizer:mailto:olivia@partner.example\r\n", "")
                                                                     .replace("ORGANIZER;CN=Olivia Organizer:mailto:olivia@partner.example\n", ""));
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", null, 0)));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertNull(invitation.getOrganizer());
    assertTrue(invitation.isHeld());
    assertFalse(invitation.isNewerRevision(), "nobody may update it");
    assertFalse(invitation.isLandable());
  }

  /**
   * An answer whose landing fails leaves the card with what the calendar held before
   * it: still held, nothing to add.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerWhoseLandingFailedKeepsWhatTheCalendarHeld() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 2)));
    captureTransmissions();
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.FAILED, null);

    CalendarInvitation invitation = service.respond(EMAIL_ID, USER, InvitationAnswer.TENTATIVE);

    assertEquals(CalendarLanding.FAILED, invitation.getLanding());
    assertEquals(InvitationAnswer.TENTATIVE, invitation.getAnswer());
    assertTrue(invitation.isHeld());
    assertEquals("/portal/dw/agenda?eventId=77", invitation.getHeldLink());
    assertFalse(invitation.isLandable(), "the calendar holds it: nothing to add");
  }

  /**
   * A mail about one occurrence of a series -- Exchange's update of a single date -- is
   * never offered for adding or removing: the calendar add-ons land series only and
   * refuse an occurrence, so the click could only fail. Its calendar copy is not asked
   * about either.
   *
   * @throws Exception never
   */
  @Test
  void oneOccurrenceOfASeriesIsNeitherAddedNorRemoved() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    givenTheCalendarPart("outlook-occurrence-request.ics");

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertTrue(invitation.isOccurrence());
    assertTrue(invitation.isAnswerable(), "the occurrence is still answered");
    assertFalse(invitation.isLandable(), "no add-on lands one occurrence");
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).lookUpHeld(any());

    givenTheCalendarPartText(fixtureText("outlook-occurrence-request.ics").replace("METHOD:REQUEST", "METHOD:CANCEL"));
    assertFalse(service.getInvitation(EMAIL_ID, USER).isRemovable(), "no add-on removes one occurrence");
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * The answer the organiser already has for this revision is not sent a second time
   * (board story A4: answered on a phone, then clicked again on the card): the one the
   * user's calendar holds, or the one given from here. Another answer is sent, and so
   * is any answer to a newer revision. The PARTSTAT the sender wrote on the user's line
   * is not an answer the organiser has from the user.
   *
   * @throws Exception never
   */
  @Test
  void theAnswerTheOrganiserHasIsNotSentTwice() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 2)));
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();

    assertEquals(CalendarInvitationService.ALREADY_ANSWERED,
                 assertThrows(IllegalArgumentException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    assertTrue(factories.isEmpty(), "the calendar's answer is not sent again");
    verify(invitationLandingService, never()).land(any(), any());
    verify(settingService, never()).set(any(), any(), anyString(), any());

    service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED);
    assertEquals(1, factories.size(), "changing the answer stays possible");

    // A newer revision than the calendar's copy: its answer is asked again.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 1)));
    service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(2, factories.size());

    // Nothing held: the answer given from here to this revision is the one the organiser has.
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(null));
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"TENTATIVE\",\"sequence\":2,\"answeredAt\":1}"));
    assertEquals(CalendarInvitationService.ALREADY_ANSWERED,
                 assertThrows(IllegalArgumentException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.TENTATIVE)).getMessage());
    assertEquals(2, factories.size());
    service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(3, factories.size());

    // The sender's PARTSTAT on the user's line is no answer of theirs.
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key)).thenReturn(null);
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Test User",
                                                                               "PARTSTAT=ACCEPTED;RSVP=TRUE;CN=Test User"));
    service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(4, factories.size());
  }

  /**
   * An answer whose landing failed leaves the calendar's copy saying the earlier
   * answer: the organiser was told the new one, the copy says the old one, and which
   * the organiser read last is not known -- so neither click is refused. Once the copy
   * and the answer given from here agree, that answer is not sent again.
   *
   * @throws Exception never
   */
  @Test
  void afterAFailedLandingNoAnswerIsRefusedAsAlreadyGiven() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    when(invitationLandingService.lookUpHeld(any())).thenReturn(heldCopy(new HeldInvitation(77L, "/portal/dw/agenda?eventId=77", InvitationAnswer.ACCEPTED, 2)));
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.FAILED, null);
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    List<SettingValue<?>> remembered = new ArrayList<>();
    doAnswer(call -> remembered.add(call.getArgument(3))).when(settingService)
                                                         .set(eq(Context.USER.id(USER)), eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE), eq(key), any());
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> remembered.isEmpty() ? null : remembered.get(remembered.size() - 1));

    assertEquals(CalendarLanding.FAILED, service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED).getLanding());
    assertEquals(1, factories.size(), "the decline left");

    // The copy still says Accepted, the organiser was told Declined: Accept goes out.
    CalendarInvitation accepted = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(2, factories.size(), "the acceptance is not refused as already given");
    assertEquals(InvitationAnswer.ACCEPTED, accepted.getAnswer());

    // The copy and the answer given from here now agree: Accept is not sent again.
    assertEquals(CalendarInvitationService.ALREADY_ANSWERED,
                 assertThrows(IllegalArgumentException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    assertEquals(2, factories.size());
  }

  /**
   * The PARTSTAT the sender wrote on the user's own line -- an organiser's update mailed
   * after the user answered elsewhere, say -- is the sender's copy speaking: the card
   * shows no answer of the user's, Accept is sent when clicked, and a DECLINED there
   * does not take "Add to my calendar" away.
   *
   * @throws Exception never
   */
  @Test
  void theSendersPartStatIsNeverShownAsTheUsersAnswer() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    List<EmailBoxService.OutgoingMessageFactory> factories = captureTransmissions();
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Test User",
                                                                               "PARTSTAT=ACCEPTED;RSVP=TRUE;CN=Test User"));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertNull(invitation.getAnswer(), "no \"You accepted\", no highlighted Accept");
    assertTrue(invitation.getAttendees().stream().anyMatch(attendee -> ME.equals(attendee.getAddress()) && "ACCEPTED".equals(attendee.getPartStat())),
               "the organiser's copy still lists what it lists");
    service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);
    assertEquals(1, factories.size(), "the click sends the answer");

    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Test User",
                                                                               "PARTSTAT=DECLINED;RSVP=TRUE;CN=Test User"));
    invitation = service.getInvitation(EMAIL_ID, USER);
    assertNull(invitation.getAnswer());
    assertTrue(invitation.isLandable(), "nothing says the user declined");
  }

  /**
   * "Add to my calendar" lands the invitation without an answer: nothing is sent,
   * nothing is remembered, and the add-on is handed the message with no answer.
   *
   * @throws Exception never
   */
  @Test
  void addingWithoutAnsweringSendsNothing() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");

    CalendarInvitation invitation = service.addToCalendar(EMAIL_ID, USER);

    assertEquals(CalendarLanding.LANDED, invitation.getLanding());
    assertNull(landing.getValue().answer());
    assertEquals("REQUEST", landing.getValue().method());
    assertEquals("weekly-sync@google.com", landing.getValue().uid());
    assertNull(invitation.getAnswer());
    verifyNothingSent();
    verify(settingService, never()).set(any(), any(), anyString(), any());

    // An answer already given for this revision goes with it, so the calendar
    // says what the organiser was told; after a decline nothing is offered.
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"TENTATIVE\",\"sequence\":2,\"answeredAt\":1}"));
    service.addToCalendar(EMAIL_ID, USER);
    assertEquals(InvitationAnswer.TENTATIVE, landing.getValue().answer());
    verifyNothingSent();
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"DECLINED\",\"sequence\":2,\"answeredAt\":1}"));
    assertFalse(service.getInvitation(EMAIL_ID, USER).isLandable(), "declined: nothing to add");
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
  }

  /**
   * "Add to my calendar" on an invitation whose sender wrote an answer on the user's own
   * attendee line lands it unanswered: that PARTSTAT is the sender's, not an answer the
   * user gave, and the organiser was told nothing by them.
   *
   * @throws Exception never
   */
  @Test
  void addingNeverLandsTheSendersPartStatAsTheUsersAnswer() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    givenTheCalendarPartText(fixtureText("google-weekly-request.ics").replace("PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Test User",
                                                                               "PARTSTAT=ACCEPTED;RSVP=TRUE;CN=Test User"));
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.LANDED, "/portal/dw/agenda?eventId=77");

    service.addToCalendar(EMAIL_ID, USER);

    assertNull(landing.getValue().answer(), "the sender's PARTSTAT is not the user's answer");
    verifyNothingSent();

    // An answer the user gave from here to this revision still goes with it.
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(call -> SettingValue.create("{\"answer\":\"TENTATIVE\",\"sequence\":2,\"answeredAt\":1}"));
    service.addToCalendar(EMAIL_ID, USER);
    assertEquals(InvitationAnswer.TENTATIVE, landing.getValue().answer());
  }

  /**
   * "Remove from my calendar" hands the organiser's cancellation to the add-on; a
   * cancellation is never added, and an invitation is never removed.
   *
   * @throws Exception never
   */
  @Test
  void aCancellationIsRemovedOnRequestAndNeverAdded() throws Exception {
    when(invitationLandingService.holdsCalendarFor(USER)).thenReturn(true);
    givenTheCalendarPart("allday-cancel.ics");
    ArgumentCaptor<InvitationLanding> landing = ArgumentCaptor.forClass(InvitationLanding.class);
    givenTheLanding(landing, CalendarLanding.REMOVED, null);

    CalendarInvitation invitation = service.removeFromCalendar(EMAIL_ID, USER);

    assertEquals(CalendarLanding.REMOVED, invitation.getLanding());
    assertEquals("CANCEL", landing.getValue().method());
    assertNull(landing.getValue().answer());
    assertEquals(CalendarInvitationService.CANCELLED,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    givenTheCalendarPart("google-weekly-request.ics");
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verifyNothingSent();
  }

  /**
   * Nothing lands where it cannot: no add-on holding a calendar for the user, or a
   * shared mailbox's message.
   *
   * @throws Exception never
   */
  @Test
  void whatCannotLandIsRefused() throws Exception {
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalArgumentException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());

    // A shared mailbox's message is refused before any calendar is asked about.
    givenASharedMailbox();
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalAccessException.class, () -> service.addToCalendar(EMAIL_ID, USER)).getMessage());
    assertEquals(CalendarInvitationService.NOT_LANDABLE,
                 assertThrows(IllegalAccessException.class, () -> service.removeFromCalendar(EMAIL_ID, USER)).getMessage());
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * An answer that did not leave lands nowhere: the calendar follows the REPLY, never
   * the other way round.
   *
   * @throws Exception never
   */
  @Test
  void anAnswerThatDidNotLeaveLandsNowhere() throws Exception {
    doThrow(new SmtpTransmitter.TransmissionException(SmtpTransmitter.Phase.SEND, new Exception("lost")))
                                                                                                        .when(emailBoxService)
                                                                                                        .transmitAsUser(eq(USER), any());
    assertThrows(IllegalStateException.class, () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED));
    verify(invitationLandingService, never()).land(any(), any());
  }

  /**
   * The answer given is shown again for the sequence it answered, and no longer once an
   * update raised the sequence: the organiser asks again.
   *
   * @throws Exception never
   */
  @Test
  void theAnswerGivenIsShownUntilAnUpdateAsksAgain() throws Exception {
    String key = CalendarInvitationService.answerKey(ME, "weekly-sync@google.com", null);
    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(invocation -> SettingValue.create("{\"answer\":\"TENTATIVE\",\"sequence\":2,\"answeredAt\":1}"));
    assertEquals(InvitationAnswer.TENTATIVE, service.getInvitation(EMAIL_ID, USER).getAnswer());

    when(settingService.get(Context.USER.id(USER), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key))
                                                                                                 .thenAnswer(invocation -> SettingValue.create("{\"answer\":\"TENTATIVE\",\"sequence\":1,\"answeredAt\":1}"));
    assertNull(service.getInvitation(EMAIL_ID, USER).getAnswer(), "an answer to sequence 1 is not one to sequence 2");
  }

  /**
   * An answer that may have left is remembered, so the reader does not invite a second
   * one; one that could not leave is not.
   *
   * @throws Exception never
   */
  @Test
  void onlyAnAnswerThatMayHaveLeftIsRemembered() throws Exception {
    doThrow(new SmtpTransmitter.TransmissionException(SmtpTransmitter.Phase.CONNECT, new Exception("down")))
                                                                                                           .when(emailBoxService)
                                                                                                           .transmitAsUser(eq(USER), any());
    assertEquals(CalendarInvitationService.SEND_FAILED,
                 assertThrows(IllegalStateException.class, () -> service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED)).getMessage());
    verify(settingService, never()).set(any(), any(), anyString(), any());

    doThrow(new SmtpTransmitter.TransmissionException(SmtpTransmitter.Phase.SEND, new Exception("lost")))
                                                                                                        .when(emailBoxService)
                                                                                                        .transmitAsUser(eq(USER), any());
    assertEquals(CalendarInvitationService.UNCONFIRMED,
                 assertThrows(IllegalStateException.class, () -> service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED)).getMessage());
    verify(settingService).set(any(), any(), anyString(), any());
  }

  /**
   * No answer is no answer.
   */
  @Test
  void anAnswerIsRequired() {
    assertEquals(CalendarInvitationService.INVALID_ANSWER,
                 assertThrows(IllegalArgumentException.class, () -> service.respond(EMAIL_ID, USER, null)).getMessage());
  }

  /**
   * In a shared mailbox the answer is the owner's: given for her address, on her behalf
   * when she allows it -- SENT-BY naming the delegate -- and as her otherwise.
   *
   * @throws Exception never
   */
  @Test
  void aSharedMailboxsInvitationIsAnsweredInItsOwnersName() throws Exception {
    EmailDelegation delegation = givenASharedMailbox();
    SendIdentity onBehalf = new SendIdentity(SendMode.ON_BEHALF, 100L, OWNER, "Alice", new Date());
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.ON_BEHALF)).thenReturn(onBehalf);
    List<EmailBoxService.OutgoingMessageFactory> factories = captureSharedTransmissions();

    CalendarInvitation invitation = service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED);

    assertEquals(OWNER, invitation.getAttendeeAddress());
    verify(emailBoxService).transmitFromSharedMailbox(eq(USER), eq(100L), eq(SendMode.ON_BEHALF), any());
    verify(emailBoxService, never()).transmitAsUser(anyString(), any());
    String ics = text((BodyPart) ((Multipart) factories.get(0)
                                                       .build(session(),
                                                              new InternetAddress(OWNER, "Alice"),
                                                              new InternetAddress("resolved@acme.com"))
                                                       .getContent()).getBodyPart(1));
    assertTrue(ics.contains("mailto:" + OWNER));
    assertTrue(ics.contains("SENT-BY=\"mailto:resolved@acme.com\""), "the Sender header's own address: " + ics);
    verify(settingService).set(any(), any(), eq(CalendarInvitationService.answerKey(OWNER, "weekly-sync@google.com", null)), any());
    verify(invitationLandingService, never()).land(any(), any());
    assertNull(invitation.getLanding(), "the owner's event lands in nobody's calendar from here");

    SendIdentity as = new SendIdentity(SendMode.AS, 100L, OWNER, "Alice", new Date());
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.ON_BEHALF)).thenThrow(new SendModeMissingException(SendMode.ON_BEHALF));
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.AS)).thenReturn(as);
    service.respond(EMAIL_ID, USER, InvitationAnswer.DECLINED);
    verify(emailBoxService).transmitFromSharedMailbox(eq(USER), eq(100L), eq(SendMode.AS), any());
    String asIcs = text((BodyPart) ((Multipart) factories.get(1)
                                                         .build(session(), new InternetAddress(OWNER, "Alice"), null)
                                                         .getContent()).getBodyPart(1));
    assertFalse(asIcs.contains("SENT-BY"), "as her: nothing names the delegate");
    assertSame(delegation, emailDelegationService.delegationOf(USER, SHARED_KEY));
  }

  /**
   * A shared mailbox whose owner does not let the user send in her name shows the
   * invitation, says why no answer is offered, and refuses one.
   *
   * @throws Exception never
   */
  @Test
  void aSharedMailboxWithoutConsentIsShownAndNotAnswered() throws Exception {
    givenASharedMailbox();
    when(emailDelegationService.checkSendMode(eq(USER), eq(100L), any())).thenThrow(new SendModeMissingException(SendMode.AS));

    CalendarInvitation invitation = service.getInvitation(EMAIL_ID, USER);

    assertFalse(invitation.isAnswerable());
    assertEquals(CalendarInvitationService.SEND_NOT_ALLOWED, invitation.getAnswerRefusal());
    assertEquals(CalendarInvitationService.SEND_NOT_ALLOWED,
                 assertThrows(IllegalAccessException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    verifyNothingSent();
  }

  /**
   * A consent withdrawn between the read and the send is seen at the send: nothing
   * leaves. Its mutant -- the second check removed -- sends with no identity, that is in
   * the delegate's own name for the owner's invitation.
   *
   * @throws Exception never
   */
  @Test
  void aConsentWithdrawnMeanwhileSendsNothing() throws Exception {
    givenASharedMailbox();
    SendIdentity onBehalf = new SendIdentity(SendMode.ON_BEHALF, 100L, OWNER, "Alice", new Date());
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.ON_BEHALF)).thenReturn(onBehalf)
                                                                            .thenThrow(new SendModeMissingException(SendMode.ON_BEHALF));
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.AS)).thenThrow(new SendModeMissingException(SendMode.AS));

    assertEquals(CalendarInvitationService.SEND_NOT_ALLOWED,
                 assertThrows(IllegalAccessException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    verifyNothingSent();
  }

  /**
   * A consent the send itself finds withdrawn, or a share revoked, is the same refusal:
   * nothing is remembered.
   *
   * @throws Exception never
   */
  @Test
  void aConsentRefusedAtTheSendIsTheSameRefusal() throws Exception {
    givenASharedMailbox();
    when(emailDelegationService.checkSendMode(USER, 100L, SendMode.ON_BEHALF))
                                                                            .thenReturn(new SendIdentity(SendMode.ON_BEHALF, 100L, OWNER, null, new Date()));
    doThrow(new SendModeMissingException(SendMode.ON_BEHALF)).when(emailBoxService)
                                                             .transmitFromSharedMailbox(eq(USER), eq(100L), eq(SendMode.ON_BEHALF), any());
    assertEquals(CalendarInvitationService.SEND_NOT_ALLOWED,
                 assertThrows(IllegalAccessException.class,
                              () -> service.respond(EMAIL_ID, USER, InvitationAnswer.ACCEPTED)).getMessage());
    verify(settingService, never()).set(any(), any(), anyString(), any());
  }

  /**
   * A shared mailbox's Junk is no more answered from than the user's own.
   *
   * @throws Exception never
   */
  @Test
  void aSharedMailboxsJunkIsNotAnsweredFrom() throws Exception {
    givenASharedMailbox();
    lenient().when(emailDelegationService.roleFolderKey(USER, 100L, FolderRole.JUNK)).thenReturn(SHARED_KEY);

    assertFalse(service.getInvitation(EMAIL_ID, USER).isAnswerable());
    verify(emailDelegationService, never()).checkSendMode(anyString(), anyLong(), any());
  }

  /**
   * The organiser an answer goes to is one plain address: a group or a list is refused,
   * since the transport would send to every member.
   */
  @Test
  void theOrganiserIsOnePlainAddress() throws Exception {
    assertEquals("olivia@partner.example",
                 CalendarInvitationService.organizerAddress(withOrganizer("olivia@partner.example")).getAddress());
    for (String address : List.of("team: a@x.example, b@y.example;", "a@x.example, b@y.example", "", "olivia")) {
      assertEquals(CalendarInvitationService.NOT_ANSWERABLE,
                   assertThrows(IllegalArgumentException.class,
                                () -> CalendarInvitationService.organizerAddress(withOrganizer(address))).getMessage(),
                   address);
    }
    assertThrows(IllegalArgumentException.class, () -> CalendarInvitationService.organizerAddress(new CalendarInvitation()));
  }

  /**
   * The answer is remembered per attendee address -- whatever its case -- event and
   * occurrence, under a key that says nothing of them.
   */
  @Test
  void anAnswerIsRememberedPerAddressEventAndOccurrence() {
    String key = CalendarInvitationService.answerKey(ME, "uid-1", null);
    assertTrue(key.startsWith(CalendarInvitationService.ANSWER_KEY_PREFIX));
    assertFalse(key.contains("uid-1"));
    assertEquals(key, CalendarInvitationService.answerKey(ME.toUpperCase(), "uid-1", ""));
    assertNotEquals(key, CalendarInvitationService.answerKey(ME, "uid-1", "20261013T140000"));
    assertNotEquals(key, CalendarInvitationService.answerKey(OWNER, "uid-1", null));
    assertNull(CalendarInvitationService.answerKey(null, "uid-1", null));
    assertNull(CalendarInvitationService.answerKey(ME, " ", null));
  }

  /**
   * The inline text/calendar part is preferred to an attached .ics, which is used when
   * it is the only one.
   */
  @Test
  void theInlineCalendarPartIsPreferred() {
    Email mail = new Email();
    mail.setContent(new EmailContent(""));
    mail.getContent().setAttachments(List.of(attachment("application/ics", "invite.ics", "2"),
                                             attachment("text/calendar", null, "1.3")));
    assertEquals("1.3", CalendarInvitationService.calendarPart(mail).getAttachmentRemoteId());
    mail.getContent().setAttachments(List.of(attachment("application/octet-stream", "Invite.ICS", "2")));
    assertEquals("2", CalendarInvitationService.calendarPart(mail).getAttachmentRemoteId());
    mail.getContent().setAttachments(new ArrayList<>());
    assertNull(CalendarInvitationService.calendarPart(mail));
  }

  /**
   * The add-on's answer to the next landing: it tells the invitation the outcome.
   *
   * @param landing captures what the add-on is handed
   * @param outcome what it tells
   * @param link the link it gives, or null
   */
  private void givenTheLanding(ArgumentCaptor<InvitationLanding> landing, CalendarLanding outcome, String link) {
    doAnswer(call -> {
      CalendarInvitation invitation = call.getArgument(1, CalendarInvitation.class);
      invitation.setLanding(outcome);
      invitation.setLandingLink(link);
      return null;
    }).when(invitationLandingService).land(landing.capture(), any());
  }

  /**
   * Puts the message in a folder of a mailbox Alice shared with the user, share 100.
   *
   * @return the share
   */
  private EmailDelegation givenASharedMailbox() {
    email.setFolder(SHARED_KEY);
    EmailDelegation delegation = new EmailDelegation();
    delegation.setId(100L);
    delegation.setOwnerMailbox(OWNER);
    when(emailDelegationService.delegationOf(USER, SHARED_KEY)).thenReturn(delegation);
    return delegation;
  }

  /**
   * Records the factories the service transmits with from the user's own mailbox.
   *
   * @return the factories, in order
   * @throws Exception never
   */
  private List<EmailBoxService.OutgoingMessageFactory> captureTransmissions() throws Exception {
    List<EmailBoxService.OutgoingMessageFactory> factories = new ArrayList<>();
    doAnswer(invocation -> factories.add(invocation.getArgument(1))).when(emailBoxService).transmitAsUser(eq(USER), any());
    return factories;
  }

  /**
   * Records the factories the service transmits with from a shared mailbox.
   *
   * @return the factories, in order
   * @throws Exception never
   */
  private List<EmailBoxService.OutgoingMessageFactory> captureSharedTransmissions() throws Exception {
    List<EmailBoxService.OutgoingMessageFactory> factories = new ArrayList<>();
    doAnswer(invocation -> {
      factories.add(invocation.getArgument(3));
      return OwnerCopy.FILED;
    }).when(emailBoxService).transmitFromSharedMailbox(eq(USER), anyLong(), any(), any());
    return factories;
  }

  /**
   * Fails when anything was transmitted, from any mailbox.
   *
   * @throws Exception never
   */
  private void verifyNothingSent() throws Exception {
    verify(emailBoxService, never()).transmitAsUser(anyString(), any());
    verify(emailBoxService, never()).transmitFromSharedMailbox(anyString(), anyLong(), any(), any());
  }

  /**
   * What the add-on holding the calendar answers about a held copy.
   *
   * @param held the copy, null for none
   * @return the answered lookup
   */
  private static HeldLookup heldCopy(HeldInvitation held) {
    return HeldLookup.answered(held);
  }

  /**
   * Serves a fixture as the message's calendar part.
   *
   * @param fixture the file under invitations/
   * @throws Exception never
   */
  private void givenTheCalendarPart(String fixture) throws Exception {
    givenTheCalendarPartText(fixtureText(fixture));
  }

  /**
   * Serves an iCalendar text as the message's calendar part.
   *
   * @param icalendar the text
   * @throws Exception never
   */
  private void givenTheCalendarPartText(String icalendar) throws Exception {
    lenient().when(emailBoxService.readMessagePartAndAuthors(eq(USER), any(), eq("1.3"), anyLong()))
             .thenAnswer(invocation -> new MessagePart(icalendar.getBytes(StandardCharsets.UTF_8), authorsRead()));
  }

  /**
   * The From addresses the server reads: the ones a test set, the stored From's
   * otherwise -- a message's From as the sync stored it.
   *
   * @return the addresses
   */
  private List<String> authorsRead() {
    if (authors != null) {
      return authors;
    }
    return email.getSender() == null ? List.of() : List.of(email.getSender().getAddress());
  }

  /**
   * A fixture's text.
   *
   * @param fixture the file under invitations/
   * @return its text
   * @throws Exception when it cannot be read
   */
  private String fixtureText(String fixture) throws Exception {
    try (java.io.InputStream input = getClass().getResourceAsStream("/invitations/" + fixture)) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * A received message carrying an invitation in a multipart/alternative.
   *
   * @param folder its folder
   * @return the message
   */
  private static Email invitationMail(String folder) {
    Email mail = new Email();
    mail.setId(EMAIL_ID);
    mail.setUserId(USER);
    mail.setFolder(folder);
    mail.setMailRemoteId(34L);
    mail.setMailHeaderId("<invite@partner.example>");
    // From the organiser most fixtures name.
    mail.setSender(new EmailSender("Olivia Organizer", "olivia@partner.example", null, null));
    mail.setContent(new EmailContent("<p>Invitation</p>"));
    mail.getContent().setAttachments(List.of(attachment("text/calendar", null, "1.3")));
    return mail;
  }

  /**
   * An attachment descriptor, as the sync writes it.
   *
   * @param mimeType its type
   * @param name its file name, may be null
   * @param partPath its section path
   * @return the descriptor
   */
  private static EmailAttachment attachment(String mimeType, String name, String partPath) {
    EmailAttachment attachment = new EmailAttachment();
    attachment.setMimeType(mimeType);
    attachment.setName(name);
    attachment.setAttachmentRemoteId(partPath);
    return attachment;
  }

  /**
   * An invitation whose organiser has an address.
   *
   * @param address the address
   * @return the invitation
   */
  private static CalendarInvitation withOrganizer(String address) {
    CalendarInvitation invitation = new CalendarInvitation();
    invitation.setOrganizer(new CalendarInvitationPerson("Olivia", address, null));
    return invitation;
  }

  /**
   * A setting naming a mailbox address.
   *
   * @param address the address
   * @return the setting
   */
  private static UserEmailSetting setting(String address) {
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailAddress(address);
    return setting;
  }

  /**
   * A session to build messages on.
   *
   * @return the session
   */
  private static Session session() {
    return Session.getInstance(new Properties());
  }

  /**
   * A part's text, its lines unfolded.
   *
   * @param part the part
   * @return its decoded text
   * @throws Exception when it cannot be read
   */
  private static String text(BodyPart part) throws Exception {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    part.getDataHandler().writeTo(output);
    // Unfolded (RFC 5545 §3.1): a long line is folded at 75 octets.
    return output.toString(StandardCharsets.UTF_8).replace("\r\n ", "");
  }
}
