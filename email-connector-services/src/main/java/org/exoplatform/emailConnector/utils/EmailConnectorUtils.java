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

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.activation.DataHandler;
import javax.imageio.ImageIO;
import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;

import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Tag;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.portal.application.PortalRequestContext;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.portal.webui.util.Util;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.Query;
import org.exoplatform.services.organization.User;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;

import lombok.SneakyThrows;

public class EmailConnectorUtils {

  /**
   * The JVM property naming this node in the sync-state table's claims. Set it
   * on every node of a cluster ({@code exo.cluster.node.name} is the platform's
   * own name for it); left blank, the hostname stands in, which two JVMs on one
   * host would then share.
   */
  public static final String   SYNC_NODE_NAME_PROPERTY = "exo.cluster.node.name";

  /**
   * The header a message says who wrote it in, to prefetch with the messages whose
   * author is read ({@link #fromAddresses(Message)}).
   */
  public static final String   HEADER_FROM = "From";

  /**
   * The JVM property setting how many minutes a mailbox sync claim stands before
   * any node may take it over: the crash recovery of a node that died mid-sync.
   * Not administrable on purpose; sixty minutes covers the measured first
   * download of a large mailbox several times over.
   */
  public static final String   SYNC_CLAIM_STALE_MINUTES_PROPERTY = "email.connector.sync.claim.stale.minutes";

  private static final int     DEFAULT_SYNC_CLAIM_STALE_MINUTES = 60;

  /**
   * The JVM property setting how many minutes a mailbox's activity stamp stands
   * before the next opening of the mailbox writes a new one. The stamp decides the
   * sync tier to the day, so a stamp a few minutes old says everything a fresh
   * one would; the throttle turns the listing's write into a no-op UPDATE for
   * everyone who keeps the drawer open. Not administrable on purpose.
   */
  public static final String   SYNC_ACTIVITY_THROTTLE_MINUTES_PROPERTY = "email.connector.sync.activity.throttle.minutes";

  private static final int     DEFAULT_SYNC_ACTIVITY_THROTTLE_MINUTES = 10;

  // Resolved once: the hostname lookup behind it can take seconds on a machine
  // with no reverse DNS, and the answer does not change while the JVM runs.
  private static volatile String syncNodeName;

  // Chosen from measurements on a real mailbox at 500, 1000 and 5000 messages. Every size
  // works and the cost is linear, so the number is a trade rather than a limit: at a
  // thousand a full reset takes about five minutes, a sync that finds nothing new costs two
  // or three seconds, and the cached bodies come to some sixty megabytes per user. Five
  // thousand is supported and stays available to administrators, but it multiplies all
  // three -- and the routine sync cost is paid by every user on every period, so it is the
  // one that adds up on a busy server rather than the reset anybody actually notices.
  public static final int      DEFAULT_EMAIL_BOX_CACHE_SIZE =
                                          Integer.parseInt(System.getProperty("email.connector.sync.emails.number", "1000"));

  // The window of a folder of a mailbox somebody else shared with this user, against the
  // thousand of their own above. Smaller on purpose and not by timidity: the mirror is one
  // copy PER DELEGATE (the delegation design keeps USER_ID meaning "the viewer", so five
  // delegates of one mailbox are five windows of rows and five sets of bodies), and the
  // three mitigations that make that duplication affordable are this cap, the INBOX-only
  // default, and no sync at all while the delegate is not looking at the mailbox. A
  // delegate is assisting with somebody's mail, not archiving it: three hundred recent
  // messages is what that job reads, and the server is still searchable past the window.
  public static final int      DEFAULT_DELEGATED_EMAIL_BOX_CACHE_SIZE =
                                          Integer.parseInt(System.getProperty("email.connector.sync.delegated.emails.number", "300"));

  public static final String   OPEN_EMAIL              = "exo.email.openEmail";

  public static final String   SEND_EMAIL              = "exo.email.sendEmail";

  // Broadcast once a mail sent in a shared mailbox owner's name went out (EXO-90583):
  // source = the sender, data = the shape, ON_BEHALF or AS. Beside SEND_EMAIL, whose
  // String payload other add-ons may read, rather than inside it.
  public static final String   SEND_EMAIL_IN_OWNERS_NAME = "exo.email.sendEmailInOwnersName";

  public static final String   ACCESS_WEBMAIL          = "exo.email.accessWebmail";

  // Broadcast after a sync when new emails were fetched: source = username,
  // data = the new emails' IMAP UIDs (mailRemoteIds). Lets other add-ons react
  // to freshly-arrived mail (e.g. the enterprise AI auto-categorization).
  // A large sync broadcasts this SEVERAL times, one group of messages at a time,
  // so a consumer can start working while the rest of the mailbox is still
  // downloading; NEW_EMAILS_SYNC_COMPLETED marks the end of the run.
  public static final String   NEW_EMAILS_SYNCED       = "exo.email.newEmailsSynced";

  // Broadcast once per inbox sync, after the last NEW_EMAILS_SYNCED group: source =
  // username, data = ALL the IMAP UIDs this sync cached. This is the "no more groups
  // are coming" signal a consumer needs for whole-run work -- per-message events can
  // never tell it when a conversation split across groups is finally complete.
  public static final String   NEW_EMAILS_SYNC_COMPLETED = "exo.email.newEmailsSyncCompleted";

  /** Raised whenever a user's unread count may have changed (sync or read status update). */
  public static final String   UNREAD_EMAILS_CHANGED   = "exo.email.unreadEmailsChanged";
  // Broadcast once the WHOLE run is over -- inbox, Sent and Archive -- rather than at
  // the end of the inbox alone: source = username, data = the UIDs the inbox cached.
  //
  // The distinction is not academic. Work that reads more than the inbox must not
  // start when NEW_EMAILS_SYNC_COMPLETED fires, because Sent is cached seconds later:
  // the contact backfill did exactly that, read an empty Sent folder on a first
  // connection, collected nobody, and marked itself permanently done. Not broadcast
  // for an inbox-only sync, which never caches Sent at all.
  public static final String   MAILBOX_SYNC_COMPLETED    = "exo.email.mailboxSyncCompleted";

  // Broadcast when somebody asks for a conversation to be summarised: source =
  // username, data = the thread id. A REQUEST and not a result -- this add-on has no
  // summariser in it, and is not going to grow one. Whoever can write a summary
  // listens for this and calls back through EmailBoxService#saveThreadAiSummary.
  //
  // Which means a deployment with nothing listening is a supported deployment, not a
  // broken one: the request goes nowhere, the reader keeps answering "there is none",
  // and no part of this add-on waits for an answer it might not get. That is why the
  // endpoint behind it answers 202 rather than 200 -- it has accepted a request, and
  // is honestly unable to promise anything came of it.
  public static final String   THREAD_AI_SUMMARY_REQUESTED = "exo.email.threadAiSummaryRequested";

  // A REQUEST, as THREAD_AI_SUMMARY_REQUESTED is (EXO-90654): the owner's mail filters
  // queued matches for an assistant. Source = the owner's username, data = the ids of
  // the EMAIL_FILTER_MATCH rows now PENDING. The rule's other actions wait with them:
  // they run when the glue reports the assistant done, through
  // EmailFilterService.applyPostActions. Only broadcast when the glue declared itself
  // as an EmailFilterAgentHandler bean; a deployment without one never queues a match
  // (it is recorded SKIPPED_DISABLED and its actions run at once), and the matches a
  // removed glue left waiting are released by EmailFilterAgentSweepJob after boot.
  public static final String   FILTER_AGENT_REQUESTED      = "exo.email.filterAgentRequested";

  /**
   * A mail of the owner's inbox just got a category, whoever put it there: the AI
   * categorizer, the user, the MCP tool or a filter's own action. Source = the owner's
   * username, data = an {@code EmailCategoryAdded} -- the category and the INBOX UIDs of
   * the mails whose link stuck. The owner's mail filters with a category condition run on
   * them then, rather than at sync, when no mail has a category yet.
   */
  public static final String   EMAIL_CATEGORY_ADDED        = "exo.email.categoryAdded";

  public static final String   EMAIL_FEATURE           = "email";

  /** The name a message downloaded as {@code .eml} takes when its subject gives none. */
  public static final String   EML_DEFAULT_NAME        = "message";

  /** The longest subject part of an {@code .eml} file name, in code points. */
  public static final int      EML_NAME_MAX_LENGTH     = 100;

  private static final int     DEFAULT_AVATAR_WIDTH    = 350;

  private static final int     DEFAULT_AVATAR_HEIGHT   = 350;

  private static final Pattern MOJIBAKE_PATTERN        = Pattern.compile("[ÃÂâ][\u0080-\u00BF]");

  /**
   * What a file name may not hold on any desktop system: control and invisible format
   * characters (a bidirectional override would show "…eml.exe" reversed), and the
   * path and wildcard characters Windows refuses.
   */
  private static final Pattern EML_NAME_UNSAFE         = Pattern.compile("[\\p{Cc}\\p{Cf}\\\\/:*?\"<>|]");

  /**
   * The names Windows reserves for devices, whatever the extension: a file named so cannot
   * be created there.
   */
  private static final Pattern WINDOWS_DEVICE_NAME     = Pattern.compile("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?");

  private static final Log     LOG                     = ExoLogger.getLogger(EmailConnectorUtils.class);

  // Who a sender's or a recipient's address belongs to, when a message is read with its
  // profiles: the EmailSenderProfileService registers its own matching and cache here
  // (EXO-90891); until it has, the account address alone (getUserProfileByEmail).
  private static final AtomicReference<Function<String, Profile>> SENDER_PROFILE_RESOLVER = new AtomicReference<>();

  // The picture of the reading user's own contact at a sender's address, (reader,
  // address) -> URL or null: the EmailSenderProfileService registers its lookup here
  // (EXO-90908); until it has, no contact picture.
  private static final AtomicReference<BiFunction<String, String, String>> CONTACT_PHOTO_RESOLVER = new AtomicReference<>();

  /**
   * Extracts a message's displayable body and attachment descriptors, without
   * measuring anything — the historical entry point, kept for callers (and tests)
   * that do not care about the fetch count.
   *
   * @param messageUid the message's IMAP UID, stamped on attachment descriptors
   * @param message the live message
   * @return the extracted content, never null
   */
  public static EmailContent getMessageContent(long messageUid, Message message) {
    return getMessageContent(messageUid, message, null);
  }

  /**
   * Extracts a message's displayable body and attachment descriptors, counting the
   * MIME part bodies actually pulled from the server as it goes. Each leaf part read
   * here is its own {@code FETCH BODY[n]} round trip — the structure comes free with
   * the batched CONTENT_INFO fetch, but every text body and every inline {@code cid:}
   * image does not. The counter exists to answer one sizing question with data
   * instead of suspicion: whether deferring inline-image download to message-open is
   * worth building, which is exactly the ratio of parts fetched to messages fetched.
   *
   * @param messageUid the message's IMAP UID, stamped on attachment descriptors
   * @param message the live message
   * @param fetchedParts incremented once per part body pulled from the server; null
   *          when nobody is measuring
   * @return the extracted content, never null
   */
  @SneakyThrows
  public static EmailContent getMessageContent(long messageUid, Message message, LongAdder fetchedParts) {
    EmailContent content = new EmailContent("");
    try {
      if (message.isMimeType("text/*")) {
        countPartFetch(fetchedParts);
        content = safeGetContent(message);
      } else if (message.getContent() instanceof MimeMultipart) {
        content = getHtmlFromMimeMultipart(messageUid, (MimeMultipart) message.getContent(), null, fetchedParts);
      }
    } catch (Exception e) {
      // Reads nothing from the message: its envelope may be what the server cannot return.
      LOG.warn("Error extracting content from message with UID {}", messageUid, e);
    }
    String bodyText = content.getBody() != null ? content.getBody().trim() : "";
    content.setBody(bodyText);
    return content;
  }

  /**
   * Records one MIME part body pulled from the server, when a measurement is running.
   * A {@link LongAdder} because the body prefetch workers extract content on their own
   * threads — the counter is shared memory, never a database touch, so worker purity
   * holds.
   *
   * @param fetchedParts the sync's counter, or null when nobody is measuring
   */
  private static void countPartFetch(LongAdder fetchedParts) {
    if (fetchedParts != null) {
      fetchedParts.increment();
    }
  }

  /** Nobody typed this: a newsletter, receipt, alert or automated report. */
  public static final String MAIL_TYPE_AUTOMATED = "automated";

  /** Relayed by a discussion list; usually written by a person, so judge the sender. */
  public static final String MAIL_TYPE_LIST      = "list";

  /** Mass distribution: marketing and newsletter blasts. */
  public static final String MAIL_TYPE_BULK      = "bulk";

  /** Written by a person straight to the recipient. */
  public static final String MAIL_TYPE_PERSONAL  = "personal";

  /**
   * How the message reached the mailbox, from the distribution headers captured at sync.
   * <p>
   * Order matters and is deliberate. {@code automated} is tested first, so a bot posting to a
   * mailing list is still machine mail. {@code list} requires a postable {@code List-Post}
   * alongside {@code List-Id}: discussion lists set both, marketing senders rarely set
   * List-Post, and some senders emit List-Id on plain marketing -- so List-Id alone cannot
   * separate a colleague writing to a group from a newsletter blast. Anything left carrying
   * only List-Unsubscribe is bulk distribution.
   * <p>
   * This is transport, not authorship: {@code list} means "a person probably wrote it, judge
   * the sender", NOT "this is personal mail". A newsletter relayed into a group is still
   * automated, which is exactly why {@code automated} outranks {@code list}.
   *
   * @param email the message to classify
   * @return one of {@link #MAIL_TYPE_AUTOMATED}, {@link #MAIL_TYPE_LIST},
   *         {@link #MAIL_TYPE_BULK} or {@link #MAIL_TYPE_PERSONAL}
   */
  public static String getMailType(Email email) {
    if (email == null) {
      return MAIL_TYPE_PERSONAL;
    }
    if (email.isAutoSubmitted()) {
      return MAIL_TYPE_AUTOMATED;
    }
    if (email.isHasListId() && email.isHasListPost()) {
      return MAIL_TYPE_LIST;
    }
    if (email.isHasListUnsubscribe() || email.isHasListId()) {
      return MAIL_TYPE_BULK;
    }
    return MAIL_TYPE_PERSONAL;
  }

  /**
   * The file name a message is downloaded under (EXO-90842): its subject, made safe for a
   * {@code Content-Disposition} header and for any desktop file system, then
   * {@code .eml}. The subject is the sender's text, so nothing in it is trusted: control
   * and format characters and the characters a file system refuses become {@code _},
   * runs of white space one space, leading and trailing dots and spaces go (a name
   * starting with a dot is hidden, one ending with a dot is refused on Windows), and the
   * whole is cut at {@link #EML_NAME_MAX_LENGTH} code points.
   *
   * @param subject the message's subject, possibly null
   * @return a non-blank file name ending in {@code .eml}
   */
  public static String emlFileName(String subject) {
    return safeFileName(subject, EML_DEFAULT_NAME, ".eml");
  }

  /**
   * A file name made of text nobody vetted -- a subject, a folder name -- by the rules of
   * {@link #emlFileName}: control, format, path and wildcard characters become
   * {@code _}, white space is collapsed, leading and trailing dots and spaces go, the
   * text is cut at {@link #EML_NAME_MAX_LENGTH} code points, and a name Windows reserves
   * for a device ({@code CON}, {@code NUL}, {@code COM1}...) gets a leading {@code _}
   * (EXO-90845: a zip entry or an {@code .mbox} named so cannot be extracted there).
   *
   * @param text the text the name is made of, possibly null
   * @param defaultName the name used when the text gives none
   * @param extension the extension, with its dot
   * @return a non-blank file name ending in the extension
   */
  public static String safeFileName(String text, String defaultName, String extension) {
    String name = text == null ? "" : EML_NAME_UNSAFE.matcher(text).replaceAll("_");
    name = name.replaceAll("\\s+", " ");
    name = StringUtils.strip(name, ". ");
    if (name.codePointCount(0, name.length()) > EML_NAME_MAX_LENGTH) {
      name = StringUtils.stripEnd(name.substring(0, name.offsetByCodePoints(0, EML_NAME_MAX_LENGTH)), ". ");
    }
    if (StringUtils.isBlank(name)) {
      name = defaultName;
    } else if (WINDOWS_DEVICE_NAME.matcher(name).matches()) {
      name = "_" + name;
    }
    return name + extension;
  }

  private static final Pattern FORWARD_SUBJECT = Pattern.compile("^\\s*(fw|fwd|tr|wg|rv)\\s*:", Pattern.CASE_INSENSITIVE);

  /**
   * Whether a person forwarded this message on rather than writing it themselves.
   * <p>
   * Worth knowing because a forward's visible content belongs to whoever wrote the original —
   * typically an automated receipt or booking confirmation — while the act that matters is a
   * person choosing to send it to the recipient. A consumer reading only the body sees the
   * machine text and misjudges the message.
   *
   * @param email the message to inspect
   * @return {@code true} when the subject carries a forward marker
   */
  public static boolean isForward(Email email) {
    return email != null && email.getSubject() != null && FORWARD_SUBJECT.matcher(email.getSubject()).find();
  }

  /**
   * The address of whoever actually wrote the message, which differs from the sender only when
   * a mailing list rewrote {@code From} to itself. Falls back to {@code Reply-To}, which lists
   * generally point at the author, and finally to nothing when the sender is already the
   * author.
   *
   * @param email the message to inspect
   * @return the original author's address, or {@code null} when the sender is the author
   */
  public static String getOriginalSender(Email email) {
    if (email == null) {
      return null;
    }
    if (StringUtils.isNotBlank(email.getOriginalSender())) {
      return email.getOriginalSender();
    }
    if (email.getReplyTo() != null && !email.getReplyTo().isEmpty() && email.getReplyTo().get(0) != null) {
      String replyTo = email.getReplyTo().get(0).getAddress();
      String sender = email.getSender() == null ? null : email.getSender().getAddress();
      if (StringUtils.isNotBlank(replyTo) && !StringUtils.equalsIgnoreCase(replyTo, sender)) {
        return replyTo;
      }
    }
    return null;
  }

  /**
   * This node's identity in the sync-state table's claims: the
   * {@value #SYNC_NODE_NAME_PROPERTY} property when it is set, the hostname
   * otherwise. It is what a restarted node uses to find the claims it left
   * behind, and what a release matches so it never clears another node's claim.
   *
   * @return the node name, never blank
   */
  public static String getSyncNodeName() {
    String name = syncNodeName;
    if (name == null) {
      name = System.getProperty(SYNC_NODE_NAME_PROPERTY);
      if (StringUtils.isBlank(name)) {
        try {
          name = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException | RuntimeException e) {
          name = "localhost";
        }
      }
      syncNodeName = name;
    }
    return name;
  }

  /**
   * The instant before which a sync claim is stale, i.e. may be taken over by
   * any node: {@code now} minus the {@value #SYNC_CLAIM_STALE_MINUTES_PROPERTY}
   * property (default {@value #DEFAULT_SYNC_CLAIM_STALE_MINUTES} minutes).
   *
   * @param now the reference instant
   * @return the staleness threshold
   */
  public static Date getSyncClaimStaleBefore(Date now) {
    int minutes = Integer.parseInt(System.getProperty(SYNC_CLAIM_STALE_MINUTES_PROPERTY,
                                                      String.valueOf(DEFAULT_SYNC_CLAIM_STALE_MINUTES)));
    return new Date(now.getTime() - minutes * 60000L);
  }

  /**
   * The instant before which a mailbox's activity stamp is old enough to be
   * rewritten: {@code now} minus the {@value #SYNC_ACTIVITY_THROTTLE_MINUTES_PROPERTY}
   * property (default {@value #DEFAULT_SYNC_ACTIVITY_THROTTLE_MINUTES} minutes).
   * The throttle is applied in the UPDATE's WHERE clause, so it holds across
   * nodes.
   *
   * @param now the reference instant
   * @return the throttle threshold
   */
  public static Date getSyncActivityThrottleBefore(Date now) {
    int minutes = Integer.parseInt(System.getProperty(SYNC_ACTIVITY_THROTTLE_MINUTES_PROPERTY,
                                                      String.valueOf(DEFAULT_SYNC_ACTIVITY_THROTTLE_MINUTES)));
    return new Date(now.getTime() - minutes * 60000L);
  }

  /**
   * The recipients of a message as the mailbox shows them: each named, and with their
   * profiles, linked to the platform user the address belongs to, the reading user
   * marked as such.
   *
   * @param messageRecipients the message's addresses of one kind (To, Cc, ...)
   * @param username the reading user, or null
   * @param withProfile whether to resolve the platform users behind them (the reader)
   * @return the recipients, empty for none
   */
  public static List<EmailRecipient> getEmailRecipients(Address[] messageRecipients, String username, boolean withProfile) {
    if (messageRecipients == null) {
      return Collections.emptyList();
    }
    return Arrays.stream(messageRecipients).filter(a -> a instanceof InternetAddress).map(a -> {
      InternetAddress ia = (InternetAddress) a;
      String profileUrl = null;
      String profileName = null;
      boolean isCurrentUser = false;
      if (username != null && withProfile) {
        Profile userProfile = senderProfile(ia.getAddress());
        if (userProfile != null) {
          profileUrl = userProfile.getUrl();
          profileName = userProfile.getFullName();
          isCurrentUser = userProfile.getIdentity().getRemoteId().equals(username);
        }
      }
      return new EmailRecipient(displayNameOf(ia.getPersonal(), ia.getAddress(), profileName),
                                ia.getAddress(),
                                profileUrl,
                                isCurrentUser);
    }).collect(Collectors.toList());
  }

  /**
   * What to call the person on this address.
   * <p>
   * The name the sender wrote wins, because it is what they chose to be called.
   * When the header carries none, a mail client shows the raw address — and for
   * somebody the platform knows that is doubly poor: the address then appears
   * twice on the row, once as the link and once beside it, while their real name
   * is a lookup away and already resolved here.
   *
   * @param headerName the personal part of the address, often null
   * @param address the address itself
   * @param profileName the platform profile's full name, or null when the
   *          address belongs to nobody here
   * @return the name to show
   */
  private static String displayNameOf(String headerName, String address, String profileName) {
    if (StringUtils.isNotBlank(headerName)) {
      return decodeHeader(headerName);
    }
    return StringUtils.isNotBlank(profileName) ? profileName : address;
  }

  /**
   * Sets who resolves a sender's or a recipient's address to a platform profile when a
   * message is read with its profiles ({@link #getEmailSender(Address, boolean)},
   * {@link #getEmailRecipients(Address[], String, boolean)}).
   *
   * @param resolver the resolver, or null for the account address alone
   */
  public static void setSenderProfileResolver(Function<String, Profile> resolver) {
    SENDER_PROFILE_RESOLVER.set(resolver);
  }

  /**
   * Sets who resolves the picture of the reading user's own contact at a sender's
   * address, when a message is read with its profiles and its sender has no platform
   * photo ({@link #getEmailSender(Address, boolean, String)}).
   *
   * @param resolver (reader, address) to the picture's URL or null; null for no contact
   *          picture
   */
  public static void setContactPhotoResolver(BiFunction<String, String, String> resolver) {
    CONTACT_PHOTO_RESOLVER.set(resolver);
  }

  /**
   * The picture of the reading user's own contact at an address, by the registered
   * resolver.
   *
   * @param reader the reading user, or null
   * @param address the sender's address
   * @return the picture's URL, or null for none, no reader or no resolver
   */
  private static String contactPhoto(String reader, String address) {
    BiFunction<String, String, String> resolver = CONTACT_PHOTO_RESOLVER.get();
    return resolver == null || StringUtils.isBlank(reader) ? null : resolver.apply(reader, address);
  }

  /**
   * The profile of the platform user an address of a message belongs to, by the
   * registered resolver, else by the account address alone.
   *
   * @param address the sender's or a recipient's address
   * @return the profile, or null for nobody
   */
  private static Profile senderProfile(String address) {
    Function<String, Profile> resolver = SENDER_PROFILE_RESOLVER.get();
    return resolver != null ? resolver.apply(address) : getUserProfileByEmail(address);
  }

  /**
   * The sender of a message as the mailbox shows it: the name, and with its profile,
   * the picture and profile link of the platform user the address belongs to, or the
   * generated initials for anybody else.
   *
   * @param messageSenderAddress the message's From address
   * @param withProfile whether to resolve the platform user behind it (the reader)
   * @return the sender, or null for an address that is not an internet address
   */
  public static EmailSender getEmailSender(Address messageSenderAddress, boolean withProfile) {
    return getEmailSender(messageSenderAddress, withProfile, null);
  }

  /**
   * The sender of a message as the mailbox shows it to a reader: the name, and with its
   * profile, the picture -- the platform user's own photo, else that of the reader's own
   * contact at the address (EXO-90908), else the platform's generated picture of a user
   * with none, else the generated initials -- and the platform user's profile link.
   *
   * @param messageSenderAddress the message's From address
   * @param withProfile whether to resolve the platform user and the picture behind it
   *          (the reader)
   * @param reader the reading user, whose own contacts alone are read; null for none
   * @return the sender, or null for an address that is not an internet address
   */
  public static EmailSender getEmailSender(Address messageSenderAddress, boolean withProfile, String reader) {
    if (messageSenderAddress instanceof InternetAddress internetAddress) {
      String avatarUrl = null;
      String profileUrl = null;
      String senderName = internetAddress.getPersonal() != null ? decodeHeader(internetAddress.getPersonal())
                                                                : internetAddress.getAddress();
      if (withProfile) {
        Profile userProfile = senderProfile(internetAddress.getAddress());
        String platformPicture = userProfile == null ? null : StringUtils.trimToNull(userProfile.getAvatarUrl());
        if (platformPicture == null || userProfile.isDefaultAvatar()) {
          // A sender's brand logo (EXO-90893) needs the message's DMARC verdict and
          // warnings, so it is offered later, per message, as EmailSender#logoUrl
          // (EmailSecurityService#decorate); the reader shows it after this contact
          // photo and before the generated pictures.
          avatarUrl = contactPhoto(reader, internetAddress.getAddress());
        }
        if (avatarUrl == null) {
          avatarUrl = platformPicture;
        }
        if (userProfile != null) {
          profileUrl = userProfile.getUrl();
          senderName = displayNameOf(internetAddress.getPersonal(), internetAddress.getAddress(), userProfile.getFullName());
        }
        if (avatarUrl == null) {
          avatarUrl = getSenderDefaultAvatar(senderName);
        }
      }
      return new EmailSender(senderName, internetAddress.getAddress(), avatarUrl, profileUrl);
    }
    return null;
  }

  /**
   * The addresses a received message says it is from: those of its {@code From}
   * header, and no other, the one reader of that header for the sender the sync stores,
   * the search results show and the organiser and proposer verdicts read.
   * {@code Message#getFrom()} is not that: on a message with no usable {@code From}
   * javax.mail answers the {@code Sender} header (the IMAP envelope's sender on IMAP),
   * so a message nobody signed would name whoever its {@code Sender} says, and take
   * that person's name, trusted-sender exemption or proposer. DMARC authenticates the
   * {@code From} domain only.
   * <p>
   * The header is parsed strictly. A message with no {@code From}, a blank one or one
   * that cannot be parsed ({@code <>}, an unbalanced quote or bracket, a missing local
   * name) has no author: the result is empty, never an exception for the sender's own
   * content. The forms in use parse: a quoted name, an RFC 2047 encoded name, an
   * {@code a@b (Name)} comment name and a list of addresses. An unquoted comma in a
   * display name ({@code Doe, John <j@x.com>}) is read as two addresses, {@code Doe}
   * then {@code j@x.com}.
   * <p>
   * On IMAP the header is read from the headers the batched fetch brought
   * ({@link #HEADER_FROM} is in the fetch profile of every read that calls this), so it
   * costs no round-trip.
   *
   * @param message the message, as the server reads it
   * @return the {@code From} addresses, empty when the message has none
   * @throws MessagingException when the message's headers cannot be read
   */
  public static Address[] fromAddresses(Message message) throws MessagingException {
    String[] headers = message.getHeader(HEADER_FROM);
    if (headers == null || headers.length == 0) {
      return new Address[0];
    }
    try {
      Address[] from = InternetAddress.parseHeader(String.join(",", headers), true);
      return from == null ? new Address[0] : from;
    } catch (AddressException e) {
      LOG.debug("The From of a message could not be parsed: it names no author", e);
      return new Address[0];
    }
  }

  public static String getEmailsLink(String username) {
    String defaultPortalOwner = "";
    PortalRequestContext pContext = null;
    try {
      pContext = Util.getPortalRequestContext();
    } catch (NullPointerException e) {
      pContext = null;
    }
    if (pContext != null) {
      defaultPortalOwner = pContext.getPortalOwner();
    } else {
      UserPortalConfigService portalConfig = CommonsUtils.getService(UserPortalConfigService.class);
      defaultPortalOwner = portalConfig == null ? null : portalConfig.getDefaultSite(username).getName();
    }
    return "/portal/" + defaultPortalOwner + "?openEmailBox=true";
  }

  /**
   * The profile of the first enabled platform user whose account carries an address,
   * looked up by equality on the stored value.
   *
   * @param email the address
   * @return the profile, or null when no user carries it or the directory cannot be read
   */
  public static Profile getUserProfileByEmail(String email) {
    if (email == null) {
      return null;
    }
    RequestLifeCycle.begin(ExoContainerContext.getCurrentContainer());
    try {
      Query query = new Query();
      query.setEmail(email);
      OrganizationService organizationService = CommonsUtils.getOrganizationService();
      // Bounded by the size the directory reports: its list refuses a load past it.
      ListAccess<User> found = organizationService.getUserHandler().findUsersByQuery(query);
      int size = Math.min(found.getSize(), 10);
      User[] users = size <= 0 ? new User[0] : found.load(0, size);
      if (users.length > 0) {
        String userName = users[0].getUserName();
        if (userName != null) {
          IdentityManager identityManager = CommonsUtils.getService(IdentityManager.class);
          Identity userIdentity = identityManager.getOrCreateUserIdentity(userName);
          return userIdentity.getProfile();
        }
      }
      return null;
    } catch (Exception e) {
      return null;
    } finally {
      RequestLifeCycle.end();
    }
  }

  /**
   * Last-resort answer to "is this body HTML" for a row cached before the mailbox
   * started recording the message's own answer. Those rows carry no Content-Type any
   * more — the message it came from is long past — so the only thing left to read is
   * the body itself.
   * <p>
   * Keyed on whether parsing yields a tag the HTML spec defines, not on whether the
   * text contains a "&lt;". Plain text saying "a &lt; b" never opens a tag (a letter
   * has to follow the "&lt;"), and the everyday "&lt;someone@example.com&gt;" does
   * tokenize as a tag but as one no HTML vocabulary knows — so both stay text, which is
   * the whole point of the test. A body carrying a single &lt;br&gt; is markup.
   * <p>
   * This is the browser-side sniffing this change exists to remove, kept for exactly
   * one case and in exactly one place: a row whose truth was never recorded. New rows
   * never reach it, and it is a guess where the flag is a fact — which is why it is
   * confined to the legacy fallback rather than being the answer for everyone.
   *
   * @param body the cached body
   * @return true when the body should be rendered as HTML
   */
  public static boolean looksLikeHtml(String body) {
    if (StringUtils.isEmpty(body)) {
      return false;
    }
    Element documentBody = Jsoup.parseBodyFragment(body).body();
    return documentBody.select("*").stream().anyMatch(element -> element != documentBody
        && Tag.isKnownTag(element.tagName()));
  }

  /**
   * Reads one MIME part's body and records, from the part's own Content-Type, whether
   * what came out is HTML or plain text. That answer is a fact carried by the message,
   * not a guess about the characters — which is why it is captured here, at the only
   * place it exists, and carried all the way to the reader.
   *
   * @param part the MIME part to read
   * @return the part's content, flagged html when the part declares {@code text/html}
   */
  private static EmailContent safeGetContent(Part part) {
    String emailBody = "";
    try {
      Object content = part.getContent();
      if (content instanceof String) {
        emailBody = (String) content;
      }
      if (content instanceof InputStream) {
        emailBody = new String(((InputStream) content).readAllBytes(), StandardCharsets.UTF_8);
      }
      EmailContent emailContent = new EmailContent(emailBody);
      emailContent.setHtml(part.isMimeType("text/html"));
      return emailContent;
    } catch (Exception e) {
      EmailContent emailContent = new EmailContent(emailBody);
      emailContent.setHtml(false);
      return emailContent;
    }
  }

  /**
   * Walks a multipart body, assembling the displayable HTML (or plain-text
   * fallback), inlining {@code cid:} images as data URLs and describing the
   * attachments. Navigating the multipart tree is free — the structure was fetched
   * with CONTENT_INFO — but each leaf body read (text parts, inline images) is its
   * own server round trip, which is why those reads and only those reads tick
   * {@code fetchedParts}.
   *
   * @param messageUid the message's IMAP UID, stamped on attachment descriptors
   * @param mimeMultipart the (sub-)tree to walk
   * @param parentPartNumber the IMAP section prefix of this subtree, null at the root
   * @param fetchedParts incremented once per part body pulled, null when not measuring
   * @return the assembled content, flagged html when the body came from the HTML
   *         alternative, never null
   * @throws MessagingException if the structure cannot be read
   * @throws IOException if a part's content cannot be read
   */
  private static EmailContent getHtmlFromMimeMultipart(long messageUid,
                                                       MimeMultipart mimeMultipart,
                                                       String parentPartNumber,
                                                       LongAdder fetchedParts) throws MessagingException, IOException {
    EmailContent htmlContent = null;
    EmailContent plainContent = null;
    Map<String, String> cidImageMap = new HashMap<>();
    EmailContent finalContent = new EmailContent("");
    for (int i = 0; i < mimeMultipart.getCount(); i++) {
      BodyPart bodyPart = mimeMultipart.getBodyPart(i);
      String disposition = bodyPart.getDisposition();
      String partNumber = (parentPartNumber == null ? "" : parentPartNumber + ".") + (i + 1);
      if (bodyPart.isMimeType("text/html") && htmlContent == null) {
        countPartFetch(fetchedParts);
        htmlContent = safeGetContent(bodyPart);
      } else if (bodyPart.isMimeType("text/plain") && plainContent == null) {
        countPartFetch(fetchedParts);
        plainContent = safeGetContent(bodyPart);
      } else if (bodyPart.getContent() instanceof MimeMultipart) {
        EmailContent nested = getHtmlFromMimeMultipart(messageUid, (MimeMultipart) bodyPart.getContent(), partNumber, fetchedParts);
        if (nested != null && !nested.getBody().isEmpty()) {
          if (nested.isHtml()) {
            if (htmlContent == null) {
              htmlContent = new EmailContent("");
              htmlContent.setHtml(true);
            }
            htmlContent.setBody(htmlContent.getBody() + nested.getBody());
          } else {
            if (plainContent == null) {
              plainContent = new EmailContent("");
              plainContent.setHtml(false);
            }
            plainContent.setBody(plainContent.getBody() + nested.getBody());
          }
          if (nested.getAttachments() != null) {
            if (finalContent.getAttachments() == null) {
              finalContent.setAttachments(new ArrayList<>());
            }
            finalContent.getAttachments().addAll(nested.getAttachments());
          }
        }
      } else if (bodyPart.isMimeType("image/*") && Part.INLINE.equalsIgnoreCase(disposition)) {
        String cid = getCid(bodyPart);
        if (cid != null) {
          countPartFetch(fetchedParts);
          cidImageMap.put(cid, encodeToBase64DataUrl(bodyPart));
        }
      } else if (disposition == null || Part.ATTACHMENT.equalsIgnoreCase(disposition)) {
        if (finalContent.getAttachments() == null) {
          finalContent.setAttachments(new ArrayList<>());
        }
        EmailAttachment emailAttachment = new EmailAttachment();
        emailAttachment.setName(bodyPart.getFileName());
        emailAttachment.setMimeType(new ContentType(bodyPart.getContentType()).getBaseType());
        emailAttachment.setAttachmentRemoteId(partNumber);
        emailAttachment.setMailRemoteId(messageUid);
        finalContent.getAttachments().add(emailAttachment);
      }
    }
    // Which alternative won is the answer to "is this body HTML", and until now it was
    // computed here and dropped on the floor. It has to be stamped on what we return for
    // two reasons: the reader needs it, and so does the recursion above — a nested
    // multipart (multipart/alternative inside a multipart/mixed or /related, which is
    // what a mail with an inline image or an attachment looks like) came back unflagged,
    // so its HTML body was filed as the plain alternative and, when the outer level held
    // a text/plain part of its own, appended to it: the reader was shown the plain-text
    // alternative immediately followed by the HTML one.
    if (htmlContent != null) {
      finalContent.setBody(htmlContent.getBody());
      finalContent.setHtml(true);
    } else if (plainContent != null) {
      finalContent.setBody(plainContent.getBody());
      finalContent.setHtml(false);
    }
    for (Map.Entry<String, String> entry : cidImageMap.entrySet()) {
      finalContent.setBody(finalContent.getBody().replace("cid:" + entry.getKey(), entry.getValue()));
    }
    return finalContent;
  }

  private static String getSenderDefaultAvatar(String senderName) {
    String senderNameAbbreviation = Arrays.stream(senderName.split(" "))
                                          .filter(StringUtils::isNotBlank)
                                          .map(word -> word.substring(0, 1).toUpperCase())
                                          .limit(2)
                                          .collect(Collectors.joining());
    List<Color> colorList = List.of(new Color(239, 83, 80),
                                    new Color(25, 118, 210),
                                    new Color(171, 71, 188),
                                    new Color(0, 137, 123),
                                    new Color(158, 157, 36),
                                    new Color(251, 192, 45),
                                    new Color(0, 191, 165),
                                    new Color(117, 117, 117),
                                    new Color(244, 67, 54),
                                    new Color(33, 150, 243),
                                    new Color(124, 179, 66),
                                    new Color(48, 63, 159),
                                    new Color(69, 39, 160),
                                    new Color(141, 110, 99),
                                    new Color(255, 111, 0));
    BufferedImage image = new BufferedImage(DEFAULT_AVATAR_WIDTH, DEFAULT_AVATAR_HEIGHT, BufferedImage.TYPE_INT_RGB);

    Graphics2D graphics = image.createGraphics();
    graphics.setColor(colorList.get(senderName.length() % colorList.size()));
    graphics.fillRect(0, 0, DEFAULT_AVATAR_WIDTH, DEFAULT_AVATAR_HEIGHT);
    graphics.setColor(Color.WHITE);

    graphics.setFont(new Font("Arial", Font.BOLD, 150));
    FontMetrics fm = graphics.getFontMetrics();

    int x = (DEFAULT_AVATAR_WIDTH - fm.stringWidth(senderNameAbbreviation)) / 2;
    int y = (fm.getAscent() + (DEFAULT_AVATAR_HEIGHT - (fm.getAscent() + fm.getDescent())) / 2);

    graphics.drawString(senderNameAbbreviation, x, y);
    graphics.drawImage(image, 0, 0, DEFAULT_AVATAR_WIDTH, DEFAULT_AVATAR_HEIGHT, null);
    graphics.dispose();

    ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
    try {
      ImageIO.write(image, "png", outputStream);
      String base64 = Base64.getEncoder().encodeToString(outputStream.toByteArray());
      return "data:image/png;base64," + base64;
    } catch (IOException e) {
      return null;
    }
  }

  private static String getCid(BodyPart bodyPart) throws MessagingException {
    String[] cids = bodyPart.getHeader("Content-ID");
    if (cids != null && cids.length > 0) {
      return cids[0].replaceAll("[<>]", "");
    }
    return null;
  }

  private static String encodeToBase64DataUrl(BodyPart bodyPart) {
    try {
      DataHandler handler = bodyPart.getDataHandler();
      ByteArrayOutputStream os = new ByteArrayOutputStream();
      handler.writeTo(os);
      byte[] bytes = os.toByteArray();
      String base64 = Base64.getEncoder().encodeToString(bytes);
      String mimeType = bodyPart.getContentType().split(";")[0].trim();
      return "data:" + mimeType + ";base64," + base64;
    } catch (Exception e) {
      return "";
    }
  }

  private static String decodeHeader(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      String decoded = MimeUtility.decodeText(raw);
      if (!MOJIBAKE_PATTERN.matcher(decoded).find()) {
        return decoded;
      }
      String reencoded = new String(decoded.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
      return reencoded.equals(decoded) ? decoded : reencoded;
    } catch (UnsupportedEncodingException e) {
      return raw;
    }
  }

  /**
   * The canonical form of a connector id: the decimal string of its number, so that
   * {@code +7} and {@code 007} are {@code 7}.
   *
   * @param connectorId the connector id as written
   * @return the canonical id, or null when it is blank or not a number
   */
  public static String canonicalConnectorId(String connectorId) {
    if (StringUtils.isBlank(connectorId)) {
      return null;
    }
    try {
      return String.valueOf(Long.parseLong(connectorId));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /**
   * Whether a stored connector id names a connector, compared by number. Two ids
   * that are not numbers match only when equal as text.
   *
   * @param storedConnectorId the connector id as stored
   * @param connectorId the connector's id
   * @return true when both are the same connector
   */
  public static boolean sameConnector(String storedConnectorId, Long connectorId) {
    return connectorId != null && sameConnector(storedConnectorId, String.valueOf(connectorId));
  }

  /**
   * Whether two connector ids name the same connector, compared by number. Two ids
   * that are not numbers match only when equal as text.
   *
   * @param connectorId a connector id
   * @param otherConnectorId another connector id
   * @return true when both are the same connector
   */
  public static boolean sameConnector(String connectorId, String otherConnectorId) {
    String canonical = canonicalConnectorId(connectorId);
    String otherCanonical = canonicalConnectorId(otherConnectorId);
    if (canonical == null || otherCanonical == null) {
      return StringUtils.equals(connectorId, otherConnectorId);
    }
    return canonical.equals(otherCanonical);
  }
}
