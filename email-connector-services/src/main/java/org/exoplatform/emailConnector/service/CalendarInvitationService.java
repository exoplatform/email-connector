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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.exception.SendModeUnavailableException;
import org.exoplatform.emailConnector.mcp.EmailAddressRules;
import org.exoplatform.emailConnector.model.CalendarInvitation;
import org.exoplatform.emailConnector.model.CalendarInvitationAnswer;
import org.exoplatform.emailConnector.model.CalendarInvitationPerson;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailDelegation;
import org.exoplatform.emailConnector.model.CalendarLanding;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.HeldInvitation;
import org.exoplatform.emailConnector.model.HeldLookup;
import org.exoplatform.emailConnector.model.InvitationAnswer;
import org.exoplatform.emailConnector.model.InvitationLanding;
import org.exoplatform.emailConnector.model.InvitationProbe;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MessagePart;
import org.exoplatform.emailConnector.model.ParsedInvitation;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.utils.AgendaEventLinks;
import org.exoplatform.emailConnector.utils.CalendarInvitationUtils;
import org.exoplatform.emailConnector.utils.EmailThreadingUtils;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.social.util.JsonUtils;

/**
 * Calendar invitations in mail (EXO-90840, iTIP RFC 5546 over iMIP RFC 6047): the event
 * a received mail's iCalendar part describes, as the reader shows it above the body, and
 * the attendee's Accept / Maybe / Decline, sent back to the organiser as a REPLY.
 * <p>
 * The iCalendar part is the one the sync already describes among the message's
 * attachments ({@code text/calendar}, {@code application/ics} or a {@code .ics} file),
 * read from the server when the reader asks for it, capped
 * ({@link #MAX_BYTES_PROPERTY}), and parsed by ical4j -- the library the agenda add-on
 * puts on the server's class path, which this add-on does not ship a second copy of.
 * Without it the reader shows the mail as before and says nothing about an event
 * ({@link #UNSUPPORTED}).
 * <p>
 * <b>An answer leaves only on the user's click</b> ({@link #respond}), over the user's
 * own connector, to the organiser the reader showed -- one plain address, never a
 * group -- and from the mailbox the mail is in: the user's own, or a shared mailbox's
 * owner's when she let the user send in her name (on her behalf preferred, as her
 * otherwise), with a copy in her Sent saying who sent it, as a composed mail has;
 * without that consent the invitation is shown and no answer is offered.
 * Every rule is checked again at the answer, whatever the reader was shown.
 * <p>
 * The answer given is remembered per user, attendee address and event (UID and
 * RECURRENCE-ID) with the SEQUENCE it answered, in the setting service, so the reader
 * says it again when the mail is opened later; an update that raises the sequence asks
 * again. An answer may be changed: each change sends a new REPLY, as other clients do.
 * The answer the organiser already has for this revision -- given from here, or held by
 * the user's calendar -- is not sent again ({@link #ALREADY_ANSWERED}).
 * Three limits are stated, not decided here: an answer is remembered for the user who
 * gave it, so in a shared mailbox its owner and her other delegates do not see it (the
 * owner's Sent copy is their record); remembered answers are never deleted -- one small
 * setting per answered event; and a mail whose whole body is the iCalendar object (a
 * single-part {@code text/calendar}, which iMIP allows and the mainstream clients do not
 * send) carries no part the sync describes, so it shows no event.
 * <p>
 * An event of this deployment's own Agenda -- the {@code event.ics} Agenda mails, a CalDAV
 * copy of it, or a calendar server's answer about one -- is recognised by its link back to
 * this portal ({@link AgendaEventLinks}): the card says it is an eXo meeting and links to
 * it in Agenda, where it is answered, and never offers Accept / Maybe / Decline. A REPLY,
 * a COUNTER, a REFRESH or a DECLINECOUNTER is shown as what it is, someone's answer, and
 * is never answered either.
 * <p>
 * Nothing lands in a calendar here. The add-on that holds the user's calendar, when
 * one is installed, is handed the invitation ({@link InvitationLandingService},
 * EXO-90848): answered, after the REPLY
 * left; added as it is on the user's click, answer or not; removed on their click when
 * its organiser cancelled it. For the user's own mailbox only: a shared mailbox's
 * invitation is its owner's event, and nothing here acts for anybody but the user who
 * clicked.
 * <p>
 * When the reader shows an invitation it would offer to add, the same add-on is asked
 * whether the user's calendar holds it already (EXO-90873): answered on their phone, in
 * another client, in their mail server's webmail. The card then says so, with the answer
 * the calendar holds as the user's current one, and offers to add it only when the mail
 * is the organiser's newer revision. The question is bounded and fails open
 * ({@link InvitationLandingService#lookUpHeld}): the card's own request waits for it a few
 * seconds at most, the message's body never does, and an add-on that cannot say in time
 * leaves the card as it was.
 * <p>
 * <b>Only the organiser puts an event in the user's calendar, or changes it, from a
 * mail.</b> Every attendee of a meeting knows its UID and its organiser's address, so a
 * mail's ORGANIZER line proves nothing. A mail that would add an event naming an
 * organiser, or change an event the calendar holds -- a cancellation, or a revision whose
 * SEQUENCE is higher than the held copy's -- is offered and landed only when its
 * {@code From} -- one address, as the mail server reads the message -- is the
 * ORGANIZER's address, compared on the bare address, ASCII case aside. A first copy is
 * no exception, whether the calendar holds nothing for the event or could not say in
 * time. Neither the
 * {@code Sender} nor the ORGANIZER's SENT-BY counts: SENT-BY is read from the same object
 * the check verifies, and the {@code Sender} is not what DMARC authenticates. Otherwise the card says it is not from its
 * organiser ({@link #UNVERIFIED}), offers no addition, no update and no removal, and the
 * landing is refused; it is still shown, and an invitation is still answered -- the
 * answer goes to the ORGANIZER's address. A published event naming no organiser has none
 * to compare with: it is added whoever sent it. The verdict travels with the
 * landing ({@link InvitationLanding#fromOrganizer()}), and the add-on refuses to change
 * a copy it holds without it. A {@code From} is only as good as the organiser domain's
 * DMARC policy and the receiving server's enforcement of it: this closes a forgery by
 * one header or one parameter, not a forged {@code From} from a domain that publishes
 * no policy. A delegate mailing an update from their own address, or a calendar service
 * relaying it, reads as not from its organiser.
 */
@Service
public class CalendarInvitationService {

  /** The most decoded bytes of an iCalendar part the reader parses. */
  public static final String  MAX_BYTES_PROPERTY      = "email.connector.invitation.maxBytes";

  /** The default of {@link #MAX_BYTES_PROPERTY}: 256 KiB, well above a real invitation. */
  public static final long    DEFAULT_MAX_BYTES       = 256L * 1024;

  /** The message is not the user's, or carries no invitation. */
  public static final String  NOT_FOUND               = "emailConnector.invitation.notFound";

  /** The iCalendar part is larger than {@link #MAX_BYTES_PROPERTY}. */
  public static final String  TOO_LARGE               = "emailConnector.invitation.tooLarge";

  /** The iCalendar part could not be parsed, or holds no event. */
  public static final String  UNREADABLE              = "emailConnector.invitation.unreadable";

  /** The iCalendar library is not on the server's class path (no agenda add-on). */
  public static final String  UNSUPPORTED             = "emailConnector.invitation.unsupported";

  /** No answer, or one this service does not know. */
  public static final String  INVALID_ANSWER          = "emailConnector.invitation.invalidAnswer";

  /** The invitation asks for no answer that may be given from here. */
  public static final String  NOT_ANSWERABLE          = "emailConnector.invitation.notAnswerable";

  /**
   * The organiser has this answer to this revision already: given from here, or held
   * by the user's calendar (answered on a phone, say). It is not sent twice.
   */
  public static final String  ALREADY_ANSWERED        = "emailConnector.invitation.alreadyAnswered";

  /** The event was cancelled: there is nothing left to answer. */
  public static final String  CANCELLED               = "emailConnector.invitation.cancelled";

  /** The shared mailbox's owner has not let the user send in her name. */
  public static final String  SEND_NOT_ALLOWED        = "emailConnector.invitation.sendNotAllowed";

  /** The answer could not be sent; nothing left. */
  public static final String  SEND_FAILED             = "emailConnector.invitation.sendFailed";

  /** The mail server failed after the answer may have been accepted. */
  public static final String  UNCONFIRMED             = "emailConnector.invitation.unconfirmed";

  /**
   * The event cannot be added to, or removed from, the user's calendar from here: no
   * add-on holds a calendar for them, the mail is a shared mailbox's, the event is one
   * of this deployment's own Agenda events (it lives in Agenda already), or the message
   * is not the kind asked -- somebody's answer or a cancellation to add, an invitation to
   * remove.
   */
  public static final String  NOT_LANDABLE            = "emailConnector.invitation.notLandable";

  /**
   * The mail would add an event naming an organiser to the user's calendar, or change an
   * event in it, and is not from that organiser: its {@code From} is not the
   * ORGANIZER's address alone ({@code Sender} and SENT-BY aside). Nothing is landed from it. A {@code From} is only as good as the organiser
   * domain's DMARC policy and the receiving server's enforcement of it.
   */
  public static final String  UNVERIFIED              = "emailConnector.invitation.unverified";

  /** The highest cap an administrator may set: 64 MiB, far above any calendar. */
  static final long           MAX_CAP                 = 64L * 1024 * 1024;

  /** How many attendees the reader lists at most; the count says how many there are. */
  static final int            MAX_ATTENDEES           = 50;

  /** The prefix of the setting key an answer is remembered under. */
  static final String         ANSWER_KEY_PREFIX       = "emailInvitationAnswer.";

  /** The logger. */
  private static final Log    LOG                     = ExoLogger.getLogger(CalendarInvitationService.class);

  /** The ical4j version this code is written against, the one the agenda add-on ships. */
  private static final String ICAL4J_VERSION          = "3.2.x";

  /** Whether the missing library was already said at WARN. */
  private static final AtomicBoolean LIBRARY_MISSING_LOGGED = new AtomicBoolean();

  /** A mail line's end. */
  private static final String CRLF                    = "\r\n";

  /** Reads the iCalendar part and transmits the answer. */
  @Autowired
  private EmailBoxService         emailBoxService;

  /** The user's mailbox address. */
  @Autowired
  private UserEmailSettingService userEmailSettingService;

  /** The shared mailbox a message is in, and its owner's consent. */
  @Autowired
  private EmailDelegationService  emailDelegationService;

  /** Where the answers given are remembered. */
  @Autowired
  private SettingService          settingService;

  @Autowired
  private InvitationLandingService invitationLandingService;

  /**
   * The invitation a message of the user carries, described for the reader.
   *
   * @param emailId the cached message's technical id
   * @param username the user reading it, who must own the cached row
   * @return the invitation
   * @throws ObjectNotFoundException {@link #NOT_FOUND} when the message is not the
   *           user's, or carries no iCalendar part, or no longer has it on the server
   * @throws IllegalAccessException when the user's connector is not usable
   * @throws IllegalArgumentException {@link #TOO_LARGE}, {@link #UNREADABLE} or
   *           {@link #UNSUPPORTED}
   * @throws IllegalStateException when the mailbox cannot be read
   */
  public CalendarInvitation getInvitation(long emailId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Email email = ownedEmail(emailId, username);
    return read(email, username, true).invitation();
  }

  /**
   * Answers an invitation: sends the attendee's REPLY to its organiser, remembers the
   * answer, then -- from the user's own mailbox -- lands the event in their calendar
   * when an add-on holds one. Everything the reader was shown is decided again here.
   *
   * @param emailId the cached message's technical id
   * @param username the user answering, who must own the cached row
   * @param answer the answer
   * @return the invitation, with the answer just given and what became of it in the
   *         user's calendar
   * @throws ObjectNotFoundException {@link #NOT_FOUND}
   * @throws IllegalAccessException when the user's connector is not usable, or
   *           {@link #SEND_NOT_ALLOWED} for a shared mailbox whose owner did not let the
   *           user send in her name
   * @throws IllegalArgumentException {@link #INVALID_ANSWER}, {@link #NOT_ANSWERABLE},
   *           {@link #ALREADY_ANSWERED}, {@link #CANCELLED}, {@link #TOO_LARGE}, {@link #UNREADABLE},
   *           {@link #UNSUPPORTED}, or the shared mailbox's send refusal codes
   * @throws IllegalStateException {@link #SEND_FAILED} or {@link #UNCONFIRMED}
   */
  public CalendarInvitation respond(long emailId,
                                    String username,
                                    InvitationAnswer answer) throws ObjectNotFoundException, IllegalAccessException {
    if (answer == null) {
      throw new IllegalArgumentException(INVALID_ANSWER);
    }
    Email email = ownedEmail(emailId, username);
    // Asked whether the calendar holds it: a landing that fails after the answer
    // leaves the card with what the calendar held before.
    ParsedInvitation parsed = read(email, username, true);
    CalendarInvitation invitation = parsed.invitation();
    if (invitation.isCancelled()) {
      throw new IllegalArgumentException(CANCELLED);
    }
    if (invitation.getAnswerRefusal() != null) {
      throw new IllegalAccessException(invitation.getAnswerRefusal());
    }
    if (!invitation.isAnswerable()) {
      throw new IllegalArgumentException(NOT_ANSWERABLE);
    }
    if (answer == answerTheOrganiserHas(username, invitation, parsed.recurrenceId())) {
      throw new IllegalArgumentException(ALREADY_ANSWERED);
    }
    InternetAddress organizer = organizerAddress(invitation);
    EmailDelegation delegation = emailDelegationService.delegationOf(username, email.getFolder());
    SendMode mode = delegation == null ? null : sendMode(username, delegation);
    if (delegation != null && mode == null) {
      throw new IllegalAccessException(SEND_NOT_ALLOWED);
    }
    EmailBoxService.OutgoingMessageFactory factory = new EmailBoxService.OutgoingMessageFactory() {
      @Override
      public MimeMessage build(Session session, InternetAddress from) throws MessagingException {
        return build(session, from, null);
      }

      @Override
      public MimeMessage build(Session session, InternetAddress from, InternetAddress sender) throws MessagingException {
        return buildReply(session, from, organizer, email, parsed, answer, sender == null ? null : sender.getAddress());
      }
    };
    try {
      if (delegation == null) {
        emailBoxService.transmitAsUser(username, factory);
      } else {
        emailBoxService.transmitFromSharedMailbox(username, delegation.getId(), mode, factory);
      }
    } catch (SendModeMissingException | DelegationRevokedException e) {
      // The owner withdrew her consent, or the share, since the invitation was read.
      throw new IllegalAccessException(SEND_NOT_ALLOWED);
    } catch (SmtpTransmitter.TransmissionException e) {
      if (e.getPhase() != SmtpTransmitter.Phase.SEND) {
        LOG.warn("The answer of user {} to an invitation could not be sent ({})", username, e.getPhase(), e);
        throw new IllegalStateException(SEND_FAILED, e);
      }
      // It may be out: remembered, so the reader does not invite a second one.
      remember(username, parsed, answer);
      LOG.warn("The answer of user {} to an invitation may or may not have been sent", username, e);
      throw new IllegalStateException(UNCONFIRMED, e);
    }
    remember(username, parsed, answer);
    invitation.setAnswer(answer);
    // What the reader offers was computed before this answer existed: said
    // again with it, as a later read would -- nothing to add after a decline,
    // the offer back after an acceptance that follows one.
    invitation.setLandable(delegation == null && addable(invitation) && (!invitation.isHeld() || invitation.isNewerRevision())
        && !invitation.isOrganizerUnverified() && !namesAnotherSender(parsed)
        && invitationLandingService.holdsCalendarFor(username));
    if (delegation == null) {
      if (invitation.isOrganizerUnverified()) {
        // The answer left to the organiser; a change not from them is not landed.
        invitation.setLanding(CalendarLanding.REFUSED);
      } else {
        // A mail not from its organiser is refused by land unless the calendar holds
        // the event still, whether or not the reader could ask when it read the mail.
        land(username, parsed, answer);
      }
    }
    return invitation;
  }

  /**
   * Adds the event a message describes to the user's calendar without sending an
   * answer: an invitation they do not want to answer yet, or a published event with
   * nobody to answer -- with the answer they already gave from here for this revision,
   * when they did, so the calendar says what the organiser was told; never the PARTSTAT
   * the sender wrote on the user's attendee line, and an update of a copy the calendar
   * holds keeps the answer the copy carries. From the user's own mailbox
   * only, never a cancelled event, and not after a decline. An event the calendar holds
   * already, and the mail is no newer revision of, is not handed over again: it is told
   * as already held, with its link.
   *
   * @param emailId the cached message's technical id
   * @param username the user, who must own the cached row
   * @return the invitation, with what became of it in the calendar
   * @throws ObjectNotFoundException {@link #NOT_FOUND}
   * @throws IllegalAccessException when the user's connector is not usable, or
   *           {@link #NOT_LANDABLE} for a shared mailbox's message
   * @throws IllegalArgumentException {@link #NOT_LANDABLE} when no add-on holds a
   *           calendar for the user, {@link #CANCELLED}, {@link #UNVERIFIED} when the
   *           mail would add an event naming an organiser it is not from, or change it, {@link #TOO_LARGE}, {@link #UNREADABLE} or
   *           {@link #UNSUPPORTED}
   * @throws IllegalStateException when the mailbox cannot be read
   */
  public CalendarInvitation addToCalendar(long emailId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Email email = ownedEmail(emailId, username);
    ParsedInvitation parsed = read(email, username, true);
    CalendarInvitation invitation = parsed.invitation();
    if (emailDelegationService.delegationOf(username, email.getFolder()) != null) {
      throw new IllegalAccessException(NOT_LANDABLE);
    }
    if (invitation.isCancelled()) {
      throw new IllegalArgumentException(CANCELLED);
    }
    if (invitation.isOrganizerUnverified()) {
      throw new IllegalArgumentException(UNVERIFIED);
    }
    if (invitation.isHeld() && !invitation.isNewerRevision()) {
      // Answered elsewhere since the card was shown: there is nothing to add.
      invitation.setLanding(CalendarLanding.ALREADY_HELD);
      invitation.setLandingLink(invitation.getHeldLink());
      return invitation;
    }
    if (!invitation.isLandable()) {
      throw new IllegalArgumentException(NOT_LANDABLE);
    }
    // With the answer the user already gave from here for this revision, when
    // they did: the calendar says what the organiser was told. Never the
    // PARTSTAT the sender wrote on the user's line, which is the sender's.
    land(username, parsed, givenAnswer(username, invitation, parsed.recurrenceId()));
    return invitation;
  }

  /**
   * Removes from the user's calendar the event a cancellation says is called off. From
   * the user's own mailbox only, and only for the organiser's CANCEL of a whole event,
   * sent by the organiser: the add-ons land series only, so one occurrence's
   * cancellation is not offered.
   *
   * @param emailId the cached message's technical id
   * @param username the user, who must own the cached row
   * @return the invitation, with what became of it in the calendar
   * @throws ObjectNotFoundException {@link #NOT_FOUND}
   * @throws IllegalAccessException when the user's connector is not usable, or
   *           {@link #NOT_LANDABLE} for a shared mailbox's message
   * @throws IllegalArgumentException {@link #NOT_LANDABLE} when the message is not a
   *           cancellation or no add-on holds a calendar for the user,
   *           {@link #UNVERIFIED} when it is not from its organiser,
   *           {@link #TOO_LARGE}, {@link #UNREADABLE} or {@link #UNSUPPORTED}
   * @throws IllegalStateException when the mailbox cannot be read
   */
  public CalendarInvitation removeFromCalendar(long emailId, String username) throws ObjectNotFoundException, IllegalAccessException {
    Email email = ownedEmail(emailId, username);
    ParsedInvitation parsed = read(email, username, false);
    CalendarInvitation invitation = parsed.invitation();
    if (emailDelegationService.delegationOf(username, email.getFolder()) != null) {
      throw new IllegalAccessException(NOT_LANDABLE);
    }
    if (invitation.isOrganizerUnverified()) {
      throw new IllegalArgumentException(UNVERIFIED);
    }
    if (!invitation.isRemovable()) {
      throw new IllegalArgumentException(NOT_LANDABLE);
    }
    land(username, parsed, null);
    return invitation;
  }

  /**
   * Hands the invitation to the add-on holding the user's calendar, which tells the
   * invitation what became of it.
   *
   * @param username the user, from their own mailbox
   * @param parsed the invitation
   * @param answer the answer just given, null to add or remove without one
   */
  private void land(String username, ParsedInvitation parsed, InvitationAnswer answer) {
    CalendarInvitation invitation = parsed.invitation();
    if (namesAnotherSender(parsed) && !stillHeld(username, parsed)) {
      // A mail naming an organiser and not from them is handed over only once the
      // calendar, asked just before, says it holds the event, to carry the user's
      // answer. Said only to a user whose calendar an add-on holds: for any other
      // nothing landed before, and nothing is refused now.
      if (invitationLandingService.holdsCalendarFor(username)) {
        invitation.setLanding(CalendarLanding.REFUSED);
      }
      return;
    }
    invitationLandingService.land(new InvitationLanding(username,
                                                        invitation.getAttendeeAddress(),
                                                        invitation.getMethod(),
                                                        invitation.getUid(),
                                                        parsed.recurrenceId(),
                                                        invitation.getSequence(),
                                                        answer,
                                                        parsed.icalendar(),
                                                        parsed.fromOrganizer()),
                                  invitation);
  }

  /**
   * Whether the mail names an organiser and is not from them: the case that is handed
   * over only once the calendar says it holds the event.
   *
   * @param parsed the invitation
   * @return true when it names an organiser and its {@code From} is not that organiser
   */
  private static boolean namesAnotherSender(ParsedInvitation parsed) {
    return !parsed.fromOrganizer() && organizerAddressOf(parsed.invitation()) != null;
  }

  /**
   * Whether the user's calendar holds the event the invitation is about, asked again
   * just before a landing: the reader may not have been able to ask when it read the
   * mail, and a copy it found may be gone since.
   *
   * @param username the user
   * @param parsed the invitation, which the reader told whether the calendar held it
   * @return true when the reader found the copy and the calendar still holds it
   */
  private boolean stillHeld(String username, ParsedInvitation parsed) {
    return parsed.invitation().isHeld() && invitationLandingService.lookUpHeld(probeOf(username, parsed)).held() != null;
  }

  /**
   * What the calendar is asked about an invitation.
   *
   * @param username the user
   * @param parsed the invitation
   * @return the probe
   */
  private static InvitationProbe probeOf(String username, ParsedInvitation parsed) {
    CalendarInvitation invitation = parsed.invitation();
    return new InvitationProbe(username,
                               invitation.getAttendeeAddress(),
                               invitation.getUid(),
                               parsed.recurrenceId(),
                               organizerAddressOf(invitation));
  }

  /**
   * The iCalendar part of a message: the first {@code text/calendar} part, else the first
   * {@code application/ics} part or {@code .ics} file, as the sync described the
   * message's parts.
   *
   * @param email the message, with its attachments
   * @return the part, or null when it carries none
   */
  static EmailAttachment calendarPart(Email email) {
    List<EmailAttachment> attachments = email.getContent() == null ? null : email.getContent().getAttachments();
    if (attachments == null) {
      return null;
    }
    EmailAttachment fallback = null;
    for (EmailAttachment attachment : attachments) {
      if (attachment == null || StringUtils.isBlank(attachment.getAttachmentRemoteId())) {
        continue;
      }
      String type = StringUtils.lowerCase(StringUtils.trimToEmpty(attachment.getMimeType()), Locale.ROOT);
      if ("text/calendar".equals(type)) {
        return attachment;
      }
      if (fallback == null && ("application/ics".equals(type)
          || StringUtils.endsWithIgnoreCase(StringUtils.trimToEmpty(attachment.getName()), ".ics"))) {
        fallback = attachment;
      }
    }
    return fallback;
  }

  /**
   * The user's cached message, or "not found" for anybody else's: "forbidden" would
   * confirm it exists.
   *
   * @param emailId the technical id
   * @param username the user
   * @return the message
   * @throws ObjectNotFoundException when it is not the user's, or there is none
   */
  private Email ownedEmail(long emailId, String username) throws ObjectNotFoundException {
    Email email;
    try {
      email = emailBoxService.getOwnedEmailById(emailId, username);
    } catch (IllegalAccessException e) {
      throw new ObjectNotFoundException(NOT_FOUND);
    }
    if (email == null) {
      throw new ObjectNotFoundException(NOT_FOUND);
    }
    return email;
  }

  /**
   * Reads, parses and describes a message's invitation for the user, with the address
   * they answer for, the answer they gave, whether they may answer, and -- when asked --
   * whether their calendar holds it already.
   *
   * @param email the user's message
   * @param username the user
   * @param askHeld whether to ask the add-on holding the user's calendar whether it
   *          holds the event already, a bounded wait
   * @return the invitation, decorated for the user
   * @throws ObjectNotFoundException when there is no iCalendar part any more
   * @throws IllegalAccessException when the user's connector is not usable
   */
  private ParsedInvitation read(Email email, String username, boolean askHeld) throws ObjectNotFoundException, IllegalAccessException {
    EmailAttachment part = calendarPart(email);
    if (part == null) {
      throw new ObjectNotFoundException(NOT_FOUND);
    }
    MessagePart read;
    try {
      read = emailBoxService.readMessagePartAndAuthors(username, email, part.getAttachmentRemoteId(), maxBytes());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(TOO_LARGE);
    }
    if (read == null || read.content() == null) {
      throw new ObjectNotFoundException(NOT_FOUND);
    }
    byte[] content = read.content();
    EmailDelegation delegation = emailDelegationService.delegationOf(username, email.getFolder());
    String mailboxAddress = delegation == null ? ownAddress(username) : delegation.getOwnerMailbox();
    ParsedInvitation parsed;
    try {
      parsed = CalendarInvitationUtils.parseInvitation(content, mailboxAddress, MAX_ATTENDEES);
    } catch (LinkageError e) {
      // Said once at WARN: the feature is off for everybody until the library is back.
      if (LIBRARY_MISSING_LOGGED.compareAndSet(false, true)) {
        LOG.warn("Calendar invitations in mail are not shown as events: the iCalendar library ical4j {}, which the agenda add-on "
            + "ships in the server's lib folder, is missing or incompatible", ICAL4J_VERSION, e);
      } else {
        LOG.debug("The iCalendar library is not available; an invitation is not shown as an event", e);
      }
      throw new IllegalArgumentException(UNSUPPORTED);
    } catch (Exception e) {
      // The sender's content: not an incident.
      LOG.debug("The invitation of a message of user {} could not be parsed", username, e);
      throw new IllegalArgumentException(UNREADABLE);
    }
    CalendarInvitation invitation = parsed.invitation();
    if (invitation.getAttendeeAddress() == null) {
      invitation.setAttendeeAddress(mailboxAddress);
    }
    parsed = parsed.withFromOrganizer(fromOrganizer(read.authors(), invitation));
    if (invitation.getRespondent() == null && CalendarInvitationUtils.METHOD_COUNTER.equals(invitation.getMethod())) {
      invitation.setRespondent(proposer(read.authors(), invitation));
    }
    String agendaUrl = AgendaEventLinks.localAgendaLink(invitation.getUid(), parsed.url(), ownDomain());
    if (agendaUrl != null) {
      // One of this deployment's own Agenda events: answered in Agenda, whatever the
      // method says, so the attendee's answer is recorded where the event lives.
      invitation.setExoMeeting(true);
      invitation.setAgendaUrl(agendaUrl);
    }
    if (CalendarInvitationUtils.ANSWER_METHODS.contains(invitation.getMethod())) {
      // Somebody's answer, not a question to the reader: whatever it lists for the
      // reader's address is not the reader's answer.
      invitation.setAnswer(null);
      return parsed;
    }
    InvitationAnswer given = givenAnswer(username, invitation, parsed.recurrenceId());
    if (given != null) {
      invitation.setAnswer(given);
    }
    if (invitation.isExoMeeting()) {
      return parsed;
    }
    if (asksForAnswer(email, invitation, delegation, username)) {
      boolean mayAnswer = delegation == null || sendMode(username, delegation) != null;
      invitation.setAnswerable(mayAnswer);
      invitation.setAnswerRefusal(mayAnswer ? null : SEND_NOT_ALLOWED);
    }
    // The user's own calendar, from their own mailbox: a shared mailbox's invitation
    // is its owner's event. Asked only when there is a UID to land under.
    if (delegation == null && StringUtils.isNotBlank(invitation.getUid()) && invitationLandingService.holdsCalendarFor(username)) {
      boolean fromOrganizer = parsed.fromOrganizer();
      if (askHeld && addableMethod(invitation) && !invitation.isCancelled() && !invitation.isOccurrence()) {
        HeldLookup lookup = invitationLandingService.lookUpHeld(probeOf(username, parsed));
        applyHeld(invitation, lookup.held(), fromOrganizer);
        if (lookup.held() == null && !fromOrganizer && organizerAddressOf(invitation) != null) {
          // Nothing held, or nothing said in time: a mail naming an organiser and not
          // from them is not landed as a first copy. Decided on the message, never on an
          // answer: a decline given from here is followed by an acceptance the same
          // landing would carry.
          invitation.setOrganizerUnverified(true);
        }
      }
      // Nothing to add when the calendar holds this revision already; its organiser's
      // newer one is offered, as an update.
      invitation.setLandable(addable(invitation) && (!invitation.isHeld() || invitation.isNewerRevision())
          && !invitation.isOrganizerUnverified());
      boolean cancellation = CalendarInvitationUtils.METHOD_CANCEL.equals(invitation.getMethod()) && !invitation.isOccurrence();
      invitation.setRemovable(cancellation && fromOrganizer);
      if (cancellation && !fromOrganizer) {
        invitation.setOrganizerUnverified(true);
      }
    }
    return parsed;
  }

  /**
   * Whether a mail is from the organiser of the event it carries: its {@code From} is
   * one address, the ORGANIZER's, compared on the bare address, ASCII case aside. The
   * {@code Sender} and the ORGANIZER's SENT-BY do not count: SENT-BY is read from the
   * object this verifies, and DMARC authenticates the {@code From} domain only. Only the
   * {@code From} the server read counts: the one the sync stored was read through
   * {@code getFrom()}, which answers the {@code Sender} when there is no {@code From}.
   *
   * @param from the {@code From} addresses the server read
   * @param invitation the invitation, for its ORGANIZER
   * @return false when the invitation names no organiser, or the {@code From} names
   *         no address, several addresses or another one
   */
  static boolean fromOrganizer(List<String> from, CalendarInvitation invitation) {
    String organizer = bareAddress(organizerAddressOf(invitation));
    if (organizer == null || from == null) {
      return false;
    }
    Set<String> addresses = from.stream()
                                      .map(CalendarInvitationService::bareAddress)
                                      .collect(Collectors.toCollection(HashSet::new));
    return addresses.size() == 1 && addresses.contains(organizer);
  }

  /**
   * An address as it is compared: trimmed, without a {@code mailto:} scheme, its ASCII
   * letters lower-cased and every other character kept
   * ({@link EmailAddressRules#normalisedAddress}): a full lower-casing turns some
   * non-ASCII letters into ASCII ones (the Kelvin sign into {@code k}), so a look-alike
   * would compare equal to the organiser's address.
   *
   * @param address the address
   * @return the bare address, or null when blank
   */
  private static String bareAddress(String address) {
    String bare = StringUtils.trimToNull(address);
    if (bare != null && StringUtils.startsWithIgnoreCase(bare, "mailto:")) {
      bare = StringUtils.trimToNull(bare.substring("mailto:".length()));
    }
    return bare == null ? null : EmailAddressRules.normalisedAddress(bare);
  }

  /**
   * The ORGANIZER's address.
   *
   * @param invitation the invitation
   * @return the address, or null when it names no organiser or no address
   */
  private static String organizerAddressOf(CalendarInvitation invitation) {
    return invitation.getOrganizer() == null ? null : StringUtils.trimToNull(invitation.getOrganizer().getAddress());
  }

  /**
   * Tells the invitation what the user's calendar holds of it: that it holds it, where,
   * with which answer, and whether the mail is the organiser's newer revision -- only a
   * mail naming an organiser is one: the add-ons let nobody else update an event, and a
   * published event naming none is held as it was added -- and only a mail from that
   * organiser: a higher SEQUENCE anybody else sent is no revision, and is told as not
   * from its organiser. The held answer becomes the user's current one unless the mail
   * is the newer revision: it is what the calendar, and every client of it, says the
   * user answered last -- on their phone, say, after answering from here.
   *
   * @param invitation the invitation, with the answer read so far
   * @param held the held copy, null when nothing is held
   * @param fromOrganizer whether the mail is from the event's organiser
   */
  private static void applyHeld(CalendarInvitation invitation, HeldInvitation held, boolean fromOrganizer) {
    if (held == null) {
      return;
    }
    invitation.setHeld(true);
    invitation.setHeldLink(held.link());
    invitation.setHeldResponse(held.answer());
    boolean higher = organizerAddressOf(invitation) != null && invitation.getSequence() > held.sequence();
    boolean newer = higher && fromOrganizer;
    invitation.setNewerRevision(newer);
    invitation.setOrganizerUnverified(higher && !fromOrganizer);
    if (!newer && held.answer() != null) {
      invitation.setAnswer(held.answer());
    }
  }

  /**
   * Who proposes the change a COUNTER listing several attendees carries: the attendee
   * whose address is the mail's author's, its first {@code From} address, compared as
   * {@link #bareAddress} compares; null when none is, and for a mail with no
   * {@code From}, whatever its {@code Sender} says. Read from
   * the {@code From} the server read, not from the stored sender: a row cached by an
   * earlier version of the sync holds the {@code Sender} of a mail with no {@code From}.
   *
   * @param authors the {@code From} addresses the server read
   * @param invitation the COUNTER
   * @return the attendee, or null
   */
  private static CalendarInvitationPerson proposer(List<String> authors, CalendarInvitation invitation) {
    String sender = authors == null || authors.isEmpty() ? null : bareAddress(authors.get(0));
    if (sender == null) {
      return null;
    }
    return invitation.getAttendees()
                     .stream()
                     .filter(attendee -> sender.equals(bareAddress(attendee.getAddress())))
                     .findFirst()
                     .orElse(null);
  }

  /**
   * Whether an invitation may be added to the user's calendar, the calendar being
   * there: an invitation, a published event, or an object naming no method -- a REPLY,
   * a COUNTER, a REFRESH or a DECLINECOUNTER ({@link CalendarInvitationUtils#ANSWER_METHODS})
   * speaks to an organiser, not to a calendar -- with a UID, not cancelled, about a whole
   * event rather than one occurrence of a series (the add-ons land series only, and
   * refuse an occurrence), not one of this deployment's own Agenda events (it lives in
   * Agenda already, and is answered there), and not declined by the user: the add-on
   * creates nothing for a declined event.
   *
   * @param invitation the invitation, with the answer the user gave when they did
   * @return true when "Add to my calendar" may be offered
   */
  private static boolean addable(CalendarInvitation invitation) {
    return addableMethod(invitation) && StringUtils.isNotBlank(invitation.getUid()) && !invitation.isCancelled()
        && !invitation.isOccurrence() && !invitation.isExoMeeting() && invitation.getAnswer() != InvitationAnswer.DECLINED;
  }

  /**
   * Whether the message is of a kind a calendar takes: an invitation, a published event,
   * or an object naming no method.
   *
   * @param invitation the invitation
   * @return true for a REQUEST, a PUBLISH or no method
   */
  private static boolean addableMethod(CalendarInvitation invitation) {
    return invitation.getMethod() == null || CalendarInvitationUtils.METHOD_REQUEST.equals(invitation.getMethod())
        || CalendarInvitationUtils.METHOD_PUBLISH.equals(invitation.getMethod());
  }

  /**
   * Whether an invitation asks the user for an answer that may be given from where the
   * message is: a REQUEST, not cancelled, with a UID and an organiser who is a mail
   * address other than the user's; in a received message -- never Sent, Drafts or the
   * Scheduled view, and never Junk or Trash, where answering confirms to a spammer that
   * the address is read -- of the user's mailbox, or of a shared one's Inbox or own
   * folders alike.
   *
   * @param email the message
   * @param invitation the invitation
   * @param delegation the share the message is in, null for the user's own mailbox
   * @param username the user
   * @return true when Accept / Maybe / Decline may be offered
   */
  private boolean asksForAnswer(Email email, CalendarInvitation invitation, EmailDelegation delegation, String username) {
    if (!CalendarInvitationUtils.METHOD_REQUEST.equals(invitation.getMethod()) || invitation.isCancelled()
        || StringUtils.isBlank(invitation.getUid()) || invitation.getOrganizer() == null
        || invitation.getOrganizer().getAddress() == null
        || StringUtils.equalsIgnoreCase(invitation.getOrganizer().getAddress(), invitation.getAttendeeAddress())
        || StringUtils.isBlank(invitation.getAttendeeAddress())) {
      return false;
    }
    String folder = StringUtils.defaultIfBlank(email.getFolder(), MailFolder.INBOX);
    if (StringUtils.isNotBlank(email.getDraftLocalId()) || email.isScheduled()) {
      return false;
    }
    if (delegation == null) {
      return !List.of(MailFolder.SENT, MailFolder.DRAFTS, MailFolder.SCHEDULED, MailFolder.JUNK, MailFolder.TRASH)
                  .contains(folder);
    }
    for (FolderRole role : List.of(FolderRole.SENT, FolderRole.DRAFTS, FolderRole.JUNK, FolderRole.TRASH)) {
      if (folder.equals(emailDelegationService.roleFolderKey(username, delegation.getId(), role))) {
        return false;
      }
    }
    return true;
  }

  /**
   * The shape an answer from a shared mailbox goes out in: on the owner's behalf when she
   * allows it, else as her; null when she allows neither, or sending in her name cannot
   * be used now. Decided again by {@link EmailBoxService#transmitFromSharedMailbox} at
   * the send.
   *
   * @param username the delegate
   * @param delegation the share
   * @return the shape, or null
   */
  private SendMode sendMode(String username, EmailDelegation delegation) {
    for (SendMode mode : List.of(SendMode.ON_BEHALF, SendMode.AS)) {
      try {
        emailDelegationService.checkSendMode(username, delegation.getId(), mode);
        return mode;
      } catch (SendModeMissingException | SendModeUnavailableException | ObjectNotFoundException e) {
        LOG.debug("User {} may not answer an invitation of a shared mailbox in mode {}", username, mode, e);
      } catch (RuntimeException e) {
        // A share revoked meanwhile, among others: no answer from it.
        LOG.debug("User {} may not answer an invitation of a shared mailbox", username, e);
        return null;
      }
    }
    return null;
  }

  /**
   * The organiser an answer goes to: one plain address, parsed strictly. A group, a list
   * or anything that is not one address is refused: the address is the sender's, and
   * the transport would expand a group to every member.
   *
   * @param invitation the invitation
   * @return the address
   * @throws IllegalArgumentException {@link #NOT_ANSWERABLE} when it is not one address
   */
  static InternetAddress organizerAddress(CalendarInvitation invitation) {
    String address = invitation.getOrganizer() == null ? null : invitation.getOrganizer().getAddress();
    try {
      InternetAddress[] parsed = InternetAddress.parse(StringUtils.defaultString(address), true);
      if (parsed.length != 1 || parsed[0].isGroup() || !StringUtils.equalsIgnoreCase(parsed[0].getAddress(), address)) {
        throw new IllegalArgumentException(NOT_ANSWERABLE);
      }
      parsed[0].validate();
      return parsed[0];
    } catch (AddressException e) {
      throw new IllegalArgumentException(NOT_ANSWERABLE, e);
    }
  }

  /**
   * Builds the answer mail (iMIP, RFC 6047): to the organiser, "Accepted: {title}" and
   * the like, a short text for a person and the REPLY as {@code text/calendar;
   * method=REPLY}, both alternatives of one {@code multipart/alternative}. In-Reply-To
   * and References tie it to the invitation.
   *
   * @param session the user's SMTP session
   * @param from the address it is from: the user's, or the shared mailbox owner's
   * @param organizer the organiser
   * @param email the invitation's message
   * @param parsed the invitation
   * @param answer the answer
   * @param sentBy the delegate's address when answering on the owner's behalf, else null
   * @return the mail
   * @throws MessagingException if it cannot be built
   */
  private MimeMessage buildReply(Session session,
                                 InternetAddress from,
                                 InternetAddress organizer,
                                 Email email,
                                 ParsedInvitation parsed,
                                 InvitationAnswer answer,
                                 String sentBy) throws MessagingException {
    CalendarInvitation invitation = parsed.invitation();
    String attendee = StringUtils.defaultIfBlank(invitation.getAttendeeAddress(), from.getAddress());
    String ics;
    try {
      ics = parsed.replyWriter().write(attendee, from.getPersonal(), answer, sentBy);
    } catch (java.io.IOException e) {
      throw new MessagingException("The reply to the invitation could not be written", e);
    }
    String summary = StringUtils.defaultString(invitation.getSummary());
    // The Message-ID names the domain of the address the answer is from, as a composed
    // mail in a shared mailbox owner's name does: JavaMail's own would name this
    // server's host, on the organiser's copy and on the owner's.
    String replyMessageId = "<" + UUID.randomUUID() + "@"
        + StringUtils.defaultIfBlank(StringUtils.substringAfterLast(StringUtils.defaultString(from.getAddress()), "@"), "email-connector")
        + ">";
    MimeMessage reply = new MimeMessage(session) {
      @Override
      protected void updateMessageID() throws MessagingException {
        setHeader("Message-ID", replyMessageId);
      }
    };
    reply.setFrom(from);
    reply.setRecipient(Message.RecipientType.TO, organizer);
    reply.setSubject(answer.getSubjectPrefix() + ": " + summary, StandardCharsets.UTF_8.name());
    reply.setSentDate(new Date());
    String messageId = StringUtils.trimToNull(email.getMailHeaderId());
    if (messageId != null && !EmailThreadingUtils.isSynthesizedMessageId(messageId)) {
      reply.setHeader("In-Reply-To", messageId);
      reply.setHeader("References", messageId);
    }
    MimeMultipart alternative = new MimeMultipart("alternative");
    MimeBodyPart text = new MimeBodyPart();
    text.setText(humanReadablePart(from, answer, summary), StandardCharsets.UTF_8.name());
    alternative.addBodyPart(text);
    MimeBodyPart calendar = new MimeBodyPart();
    calendar.setDataHandler(new DataHandler(new ByteArrayDataSource(ics.getBytes(StandardCharsets.UTF_8),
                                                                    "text/calendar; method=REPLY; charset=UTF-8")));
    calendar.setHeader("Content-Type", "text/calendar; method=REPLY; charset=UTF-8");
    alternative.addBodyPart(calendar);
    reply.setContent(alternative);
    reply.saveChanges();
    return reply;
  }

  /**
   * The sentence a person reads in the answer. English, whatever the user's language:
   * its reader is the organiser.
   *
   * @param from who answers
   * @param answer the answer
   * @param summary the event's title
   * @return the text
   */
  private static String humanReadablePart(InternetAddress from, InvitationAnswer answer, String summary) {
    String who = StringUtils.defaultIfBlank(from.getPersonal(), from.getAddress());
    String verb = switch (answer) {
      case ACCEPTED -> "accepted";
      case TENTATIVE -> "tentatively accepted";
      case DECLINED -> "declined";
    };
    return who + " has " + verb + " this invitation" + (StringUtils.isBlank(summary) ? "" : ": " + summary) + "." + CRLF;
  }

  /**
   * The answer the organiser surely has from the user for this revision, which is not
   * sent twice: the one every source agrees on. The answer given from here to this
   * revision, and the one the user's calendar holds when the mail is no newer than its
   * copy -- answered on a phone, or from here -- are each that answer when the other
   * says nothing, and are it together when they say the same. When they differ --
   * a landing that failed after the answer left, so the copy still says the earlier
   * one, or a phone that answered since -- which one the organiser read last is not
   * known, and none is refused. Never the PARTSTAT the sender wrote on the user's line,
   * which is the sender's.
   *
   * @param username the user
   * @param invitation the invitation, told what the calendar holds
   * @param recurrenceId the occurrence's RECURRENCE-ID, null for the series
   * @return the answer, or null when the organiser surely has none
   */
  private InvitationAnswer answerTheOrganiserHas(String username, CalendarInvitation invitation, String recurrenceId) {
    InvitationAnswer held = invitation.isHeld() && !invitation.isNewerRevision() ? invitation.getHeldResponse() : null;
    InvitationAnswer given = givenAnswer(username, invitation, recurrenceId);
    if (held == null || given == null) {
      return held == null ? given : held;
    }
    return held == given ? held : null;
  }

  /**
   * The answer the user gave from here to this revision of an event, or a later one:
   * an answer to an older revision is not this one's.
   *
   * @param username the user
   * @param invitation the invitation, for its attendee address, UID and SEQUENCE
   * @param recurrenceId the occurrence's RECURRENCE-ID, null for the series
   * @return the answer, or null
   */
  private InvitationAnswer givenAnswer(String username, CalendarInvitation invitation, String recurrenceId) {
    CalendarInvitationAnswer given = rememberedAnswer(username, invitation, recurrenceId);
    return given != null && given.getAnswer() != null && given.getSequence() >= invitation.getSequence() ? given.getAnswer()
                                                                                                          : null;
  }

  /**
   * The answer the user gave to an event from here, when there is one.
   *
   * @param username the user
   * @param invitation the invitation, for its attendee address and UID
   * @param recurrenceId the occurrence's RECURRENCE-ID, null for the series
   * @return the answer, or null
   */
  private CalendarInvitationAnswer rememberedAnswer(String username, CalendarInvitation invitation, String recurrenceId) {
    String key = answerKey(invitation.getAttendeeAddress(), invitation.getUid(), recurrenceId);
    if (key == null) {
      return null;
    }
    try {
      SettingValue<?> value = settingService.get(Context.USER.id(username), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, key);
      return value == null || value.getValue() == null ? null
                                                       : JsonUtils.fromJsonString(value.getValue().toString(),
                                                                                  CalendarInvitationAnswer.class);
    } catch (RuntimeException e) {
      LOG.debug("The answer of user {} to an invitation could not be read", username, e);
      return null;
    }
  }

  /**
   * Remembers the answer the user just gave. Best effort: the answer is out, and a
   * failure to remember it only means the reader will not say it next time.
   *
   * @param username the user
   * @param parsed the invitation
   * @param answer the answer
   */
  private void remember(String username, ParsedInvitation parsed, InvitationAnswer answer) {
    CalendarInvitation invitation = parsed.invitation();
    String key = answerKey(invitation.getAttendeeAddress(), invitation.getUid(), parsed.recurrenceId());
    if (key == null) {
      return;
    }
    try {
      settingService.set(Context.USER.id(username),
                         UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                         key,
                         SettingValue.create(JsonUtils.toJsonString(new CalendarInvitationAnswer(answer,
                                                                                                 invitation.getSequence(),
                                                                                                 System.currentTimeMillis()))));
    } catch (RuntimeException e) {
      LOG.warn("The answer of user {} to an invitation was sent and could not be remembered", username, e);
    }
  }

  /**
   * The key an answer is remembered under: a hash of the attendee address, the UID and
   * the RECURRENCE-ID, so the key stays short and says nothing of the event.
   *
   * @param attendeeAddress the address answered for
   * @param uid the event's UID
   * @param recurrenceId the occurrence's RECURRENCE-ID, null for the series
   * @return the key, or null without an address or a UID
   */
  static String answerKey(String attendeeAddress, String uid, String recurrenceId) {
    if (StringUtils.isBlank(attendeeAddress) || StringUtils.isBlank(uid)) {
      return null;
    }
    String identity = attendeeAddress.trim().toLowerCase(Locale.ROOT) + "\n" + uid.trim() + "\n"
        + StringUtils.trimToEmpty(recurrenceId);
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
      return ANSWER_KEY_PREFIX + HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  /**
   * This deployment's configured domain, the one its Agenda builds event links from.
   *
   * @return the domain, null when the portal cannot be asked
   */
  String ownDomain() {
    try {
      return CommonsUtils.getCurrentDomain();
    } catch (RuntimeException | LinkageError e) {
      LOG.debug("This deployment's domain could not be read; no invitation is recognised as its Agenda's", e);
      return null;
    }
  }

  /**
   * The user's mailbox address.
   *
   * @param username the user
   * @return the address, trimmed, or null when the user has no mailbox
   */
  private String ownAddress(String username) {
    UserEmailSetting setting = userEmailSettingService.getUserEmailSetting(username);
    return setting == null ? null : StringUtils.trimToNull(setting.getEmailAddress());
  }

  /**
   * The most bytes of an iCalendar part the reader parses ({@link #MAX_BYTES_PROPERTY}),
   * read at every use.
   *
   * @return the cap, the default when the property is not a positive number, at most
   *         {@link #MAX_CAP}
   */
  static long maxBytes() {
    try {
      long value = Long.parseLong(StringUtils.trim(System.getProperty(MAX_BYTES_PROPERTY, String.valueOf(DEFAULT_MAX_BYTES))));
      // Bounded so the reader's arithmetic on it (twice the cap, the cap plus one) cannot overflow.
      return value > 0 ? Math.min(value, MAX_CAP) : DEFAULT_MAX_BYTES;
    } catch (NumberFormatException e) {
      return DEFAULT_MAX_BYTES;
    }
  }
}
