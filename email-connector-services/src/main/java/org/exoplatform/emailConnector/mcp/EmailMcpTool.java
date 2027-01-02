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

import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.getInteger;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.emailConnector.constant.MessageKind;
import org.exoplatform.emailConnector.mcp.model.EmailAccountModel;
import org.exoplatform.emailConnector.mcp.model.EmailAttachmentModel;
import org.exoplatform.emailConnector.mcp.model.EmailDraftModel;
import org.exoplatform.emailConnector.mcp.model.EmailModel;
import org.exoplatform.emailConnector.mcp.model.EmailPageModel;
import org.exoplatform.emailConnector.mcp.model.EmailSearchHitModel;
import org.exoplatform.emailConnector.mcp.model.EmailSearchResultsModel;
import org.exoplatform.emailConnector.mcp.model.EmailThreadMessageModel;
import org.exoplatform.emailConnector.mcp.model.RefusedDocumentModel;
import org.exoplatform.emailConnector.mcp.model.ScheduledEmailModel;
import org.exoplatform.emailConnector.mcp.model.SharedMailboxModel;
import org.exoplatform.emailConnector.model.DocumentAttachments;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailBox;
import org.exoplatform.emailConnector.model.EmailCategory;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSearchCriteria;
import org.exoplatform.emailConnector.model.EmailSearchResultPage;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.EmailSignature;
import org.exoplatform.emailConnector.model.SanitizedEmailBody;
import org.exoplatform.emailConnector.model.ScheduledEmail;
import org.exoplatform.emailConnector.model.ScheduledSendStatus;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.OwnerCopy;
import org.exoplatform.emailConnector.model.RefusedDocument;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.model.SharedMailboxEntry;
import org.exoplatform.emailConnector.model.SharedMailboxFolder;
import org.exoplatform.emailConnector.model.SyncStatus;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.constant.DocumentRefusalReason;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.exception.ScheduledSendConflictException;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.exception.SendModeUnavailableException;
import org.exoplatform.emailConnector.service.EmailBoxService;
import org.exoplatform.emailConnector.service.EmailDelegationService;
import org.exoplatform.emailConnector.service.EmailScheduledSendService;
import org.exoplatform.emailConnector.service.EmailSignatureService;
import org.exoplatform.emailConnector.service.ReadReceiptService;
import org.exoplatform.emailConnector.service.UserEmailSettingService;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.emailConnector.utils.EmailHtmlSanitizer;

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.social.timezone.service.UserTimeZoneService;

/**
 * MCP tools exposing the Email Connector add-on to the AI agent (EVA). Every
 * method acts as the current user, so the caller only ever touches their own
 * email box -- or, when a tool is given a {@code mailbox}, a mailbox somebody shared
 * with them (EXO-90555), resolved among their own accepted shares and nowhere else. Read tools run without approval; compose (send/reply),
 * organize (archive/delete) and read-state (mark read/unread) tools are approval-gated: the assistant only DRAFTS
 * outward-facing actions and must never auto-send nor invent recipients.
 */
@Service
@Profile("mcp-server")
public class EmailMcpTool implements McpToolPlugin {

  private static final Log              LOG                  = ExoLogger.getLogger(EmailMcpTool.class);

  /** Hits returned when the caller names no limit: a readable page, not a dump. */
  private static final int              DEFAULT_SEARCH_LIMIT = 20;

  /**
   * How many of a conversation's messages are returned — the most recent ones. A long
   * thread is mostly its latest turns, and the older ones are usually quoted inside
   * them; twenty-five is where a conversation stops being a conversation and starts
   * being an archive.
   */
  private static final int              THREAD_MAX_MESSAGES  = 25;

  /**
   * How much of each message's body is returned. Mail bodies are largely quoted
   * history and signatures — the same sentences repeated once per message, growing
   * with the thread — so the whole of twenty-five of them is mostly the same text
   * twenty-five times.
   */
  private static final int              THREAD_BODY_MAX_CHARS = 1500;

  /**
   * The most messages one list_emails page holds (EXO-94363), whatever limit
   * is asked: a larger page was the whole mailbox in one tool result.
   */
  static final int                      MAX_LIST_LIMIT        = 50;

  /** What a draft tool says it was about to do with a draft it refuses to delete. */
  private static final String           DELETED              = "deleted";

  /** What the scheduled-send tools say they were about to do with a draft they refuse to schedule. */
  private static final String           SCHEDULED            = "scheduled";

  /** What the scheduled-send tools say they were about to do with a mail they refuse to reschedule. */
  private static final String           RESCHEDULED          = "rescheduled";

  /** What the scheduled-send tools say they were about to do with a mail they refuse to cancel. */
  private static final String           CANCELLED            = "cancelled";

  /**
   * The service's refusals of a date or of a draft to schedule, in words a model can act
   * on. No limit is named: an administrator can change them.
   */
  private static final Map<String, String> SCHEDULE_MESSAGES =
                                                            Map.of(EmailScheduledSendService.DATE_TOO_SOON,
                                                                   "send_at is too soon: pick a later time.",
                                                                   EmailScheduledSendService.DATE_TOO_FAR,
                                                                   "send_at is too far ahead: pick an earlier time.",
                                                                   EmailScheduledSendService.INVALID_TIME_ZONE,
                                                                   "time_zone is not a time zone: pass an IANA name, such as Europe/Paris.",
                                                                   EmailScheduledSendService.LIMIT_REACHED,
                                                                   "The user has as many scheduled mails as allowed: one must be sent or cancelled first.",
                                                                   EmailScheduledSendService.RECIPIENTS_MANDATORY,
                                                                   "The draft has no recipient: add one with update_email_draft first.",
                                                                   "emailConnector.scheduled.attachmentsNotStored",
                                                                   "A file of the draft is not stored on it yet: the user saves the draft in the Email app first.",
                                                                   "emailConnector.drafts.send.attachmentGone",
                                                                   "A file of the draft can no longer be read: the user removes it in the Email app first.");

  /** The HTML attribute holding an image's height. */
  private static final String           HEIGHT               = "height";

  /** The HTML style attribute. */
  private static final String           STYLE                = "style";

  /** Drafts returned when the caller names no limit. */
  private static final int              DEFAULT_DRAFTS_LIMIT = 20;

  /** The most drafts one call returns. */
  private static final int              MAX_DRAFTS_LIMIT     = 100;

  /**
   * Why a document may not be on the draft when attaching failed: the file may be there
   * anyway, which the draft's attachments in the same answer tell.
   */
  private static final String           FAILED_DOCUMENT_REFUSAL = "Attaching failed, and the file may be on the draft anyway: "
      + "check the draft's attachments in this answer, and name this document again only if its file is not among them.";

  /**
   * Why a document may not be on the draft when attaching failed and the draft could not
   * be read again to say which files it carries.
   */
  private static final String           UNKNOWN_DOCUMENT_REFUSAL = "Attaching failed, and the draft could not be read again "
      + "to say whether the file is on it: ask the user to check the draft in the Email app before naming this document again.";

  /** Why no document is on a draft that was gone when its files were added. */
  private static final String           GONE_DOCUMENT_REFUSAL = "The draft was no longer found when its files were added: "
      + "it was sent or deleted meanwhile.";

  /** Why a document named for a draft is not on it, in words the caller can relay. */
  private static final Map<DocumentRefusalReason, String> DOCUMENT_REFUSALS =
                                                            Map.of(DocumentRefusalReason.NOT_FOUND,
                                                                   "No document the user can open has this id.",
                                                                   DocumentRefusalReason.NO_ACCESS,
                                                                   "The user cannot open this document.",
                                                                   DocumentRefusalReason.NOT_A_FILE,
                                                                   "This is a folder, not a file.",
                                                                   DocumentRefusalReason.TOO_LARGE,
                                                                   String.format("The file would take the draft over the %d MB a mail may carry.",
                                                                                 EmailBoxService.MAX_OUTGOING_ATTACHMENTS_MB),
                                                                   DocumentRefusalReason.UNREADABLE,
                                                                   "The file could not be read.",
                                                                   DocumentRefusalReason.DOCUMENTS_UNAVAILABLE,
                                                                   "Documents are not available on this platform.",
                                                                   DocumentRefusalReason.FAILED,
                                                                   FAILED_DOCUMENT_REFUSAL);

  /**
   * Why no document named for a scheduled draft is on it: the draft was scheduled between
   * the change and the attachment.
   */
  private static final String           SCHEDULED_DOCUMENT_REFUSAL = "The draft is scheduled to be sent, so no file can be "
      + "added to it here: the user cancels the schedule in the Email app first.";

  /**
   * The address of the user's signature logo, as the signature service writes it, with
   * any version: the one portal image a draft carries by the platform's own doing.
   */
  private static final Pattern          SIGNATURE_LOGO_SOURCE =
                                                             Pattern.compile(Pattern.quote(EmailSignatureService.SIGNATURE_IMAGE_PATH)
                                                                 + "(?:\\?v=[0-9A-Za-z_-]{1,64})?");

  /**
   * A day of the search's range as the tool takes it: a four-digit year, so the day after
   * the last one of the range is a day {@code LocalDate} holds.
   */
  private static final Pattern          SEARCH_DAY           = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

  /** A CSS call of any function that takes an image or an address. */
  private static final Pattern          CSS_IMAGE_CALL       = Pattern.compile("(?:url|src|image|image-set|cross-fade|element)\\s*\\(",
                                                                              Pattern.CASE_INSENSITIVE);

  /** What a cut body ends with, so nobody mistakes half a message for all of it. */
  private static final String           TRUNCATION_MARKER    = "… [truncated]";

  /**
   * The service reports a refused search with a message code, the right currency
   * for REST and useless to a model. These are the same refusals in words a model
   * can act on, since it is the one that has to correct the call.
   */
  private static final Map<String, String> SEARCH_MESSAGES   =
                                                            Map.of("emailConnector.folder.notBrowsable",
                                                                   "folder must be one of INBOX, SENT or ARCHIVE.",
                                                                   "emailConnector.search.invalidDateRange",
                                                                   "until_date must be the same day as since_date or a later one.");

  /**
   * What the answer of a search that nothing narrows says (EXO-98432): an argument
   * the tool does not declare is dropped before it is called, so the model that sent one
   * learns here that nothing was searched for.
   */
  static final String                   NO_CRITERION_NOTICE  =
                                                            "No criterion narrowing the search was received, so nothing was searched for: these are only the newest emails of the folder, "
                                                                + "and total_matches is how many emails it holds (its synced copy, in a shared mailbox). Do not present them as emails matching what the user asked to find. "
                                                                + "To find something, call search_emails again with query, from, words, unread, sinceDays, since_date, until_date or message_id.";

  /**
   * The {@code identity} word for the user's own name (EXO-90585): the default, and what
   * an empty argument means.
   */
  static final String                   IDENTITY_ME          = "me";

  /** The {@code identity} word for the owner's name, the user shown as the sender. */
  static final String                   IDENTITY_OWNER_ON_BEHALF = "owner_on_behalf";

  /** The {@code identity} word for the owner's name, the user not shown. */
  static final String                   IDENTITY_OWNER       = "owner";

  private final EmailBoxService         emailBoxService;

  private final UserEmailSettingService userEmailSettingService;

  private final EmailDelegationService  emailDelegationService;

  private final ReadReceiptService      readReceiptService;

  private final EmailSignatureService   emailSignatureService;

  private final EmailScheduledSendService emailScheduledSendService;

  private final UserTimeZoneService     userTimeZoneService;

  /**
   * The tools' services.
   *
   * @param emailBoxService the mailbox service
   * @param userEmailSettingService the account binding service
   * @param emailDelegationService the shared mailboxes' service, which resolves a
   *          {@code mailbox} argument (EXO-90555)
   * @param readReceiptService the read receipts' service, whose user setting says
   *          whether a new mail asks for one when the agent does not say (EXO-93774)
   * @param emailSignatureService the signature service, which signs the drafts the tools
   *          prepare as the composer signs them (EXO-91674)
   * @param emailScheduledSendService the scheduled-send service, whose rules the
   *          scheduling tools apply as the Email app does (EXO-91996)
   * @param userTimeZoneService the platform's record of the user's time zone, which a
   *          time to send at is read in when the call names none (EXO-91996)
   */
  @Autowired
  public EmailMcpTool(EmailBoxService emailBoxService,
                      UserEmailSettingService userEmailSettingService,
                      EmailDelegationService emailDelegationService,
                      ReadReceiptService readReceiptService,
                      EmailSignatureService emailSignatureService,
                      EmailScheduledSendService emailScheduledSendService,
                      UserTimeZoneService userTimeZoneService) {
    this.emailBoxService = emailBoxService;
    this.userEmailSettingService = userEmailSettingService;
    this.emailDelegationService = emailDelegationService;
    this.readReceiptService = readReceiptService;
    this.emailSignatureService = emailSignatureService;
    this.emailScheduledSendService = emailScheduledSendService;
    this.userTimeZoneService = userTimeZoneService;
  }

  // ---------------------------------------------------------------------------
  // Shared mailboxes (EXO-90555)
  // ---------------------------------------------------------------------------

  /**
   * List the mailboxes other people shared with the user: whose, the name to pass as
   * {@code mailbox} to the email tools, the access granted, the unread count of the
   * shared inbox and which folders are available to read. Read from the user's mirror
   * alone, with no connection to any mail server; none while the user's own mail access
   * is switched off, as every other tool is then.
   *
   * @return the shared mailboxes, most recently changed first; empty when none
   */
  public List<SharedMailboxModel> listSharedMailboxes() {
    String username = getCurrentUserName();
    return emailDelegationService.getUsableSharedMailboxes(username)
                                 .stream()
                                 .map(share -> new SharedMailboxModel(share.ownerFullName(),
                                                                      share.ownerMailbox(),
                                                                      share.ownerId(),
                                                                      share.preset() == null ? "CUSTOM" : share.preset().name(),
                                                                      share.unreadCount(),
                                                                      emailDelegationService.getMirroredFolders(username, share),
                                                                      share.sentCopy(),
                                                                      identitiesOf(share)))
                                 .toList();
  }

  /**
   * The {@code identity} words the user may pass for a mail from this shared mailbox
   * besides {@value #IDENTITY_ME} (EXO-90585): the shapes the share lets them write in
   * the owner's name in now, as the mirror computed them -- the same list the composer's
   * picker is drawn from. A hint for the agent only: the send checks the share's row
   * again, whatever this said.
   *
   * @param share the shared mailbox
   * @return {@value #IDENTITY_OWNER_ON_BEHALF} and/or {@value #IDENTITY_OWNER}, in that
   *         order; empty when the user may write in their own name only
   */
  private static List<String> identitiesOf(SharedMailboxEntry share) {
    List<String> identities = new ArrayList<>();
    if (share.sendModes().contains(SendMode.ON_BEHALF)) {
      identities.add(IDENTITY_OWNER_ON_BEHALF);
    }
    if (share.sendModes().contains(SendMode.AS)) {
      identities.add(IDENTITY_OWNER);
    }
    return identities;
  }

  // ---------------------------------------------------------------------------
  // Slice 0 / existing reads (keyed off the local database id)
  // ---------------------------------------------------------------------------

  /**
   * Retrieve one stored email by its local database id (plain-text body).
   * <p>
   * Reads through the owning lookups ({@link EmailBoxService#getOwnMailboxEmailById},
   * {@link EmailBoxService#getSharedMailboxEmailById}), never the plain one, which finds
   * a row by its technical id alone. This is reached from outside -- an agent hands it an
   * id -- and an id is guessable: another user's mail is answered as not found, stricter
   * than the REST read, which answers "not allowed" and so says the row exists.
   *
   * With a {@code mailbox}, the row must sit in that shared mailbox (EXO-90555); without
   * one, in the user's own. An id of the other kind is not found, never another message.
   *
   * @param emailId the cached email's local database id, as carried by every email this
   *          toolset returns
   * @param mailbox the shared mailbox the email is in, blank for the user's own
   * @return the email, with its body flattened to plain text
   * @throws ObjectNotFoundException if no such email is cached in that mailbox, or no
   *           such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public EmailModel getEmailById(long emailId, String mailbox) throws ObjectNotFoundException, IllegalAccessException {
    // Own mailbox (EXO-90557) unless one is named: a row of a mailbox somebody shared
    // with the user is its owner's mail, handed out only to a caller who named it.
    SharedMailboxEntry share = sharedMailbox(mailbox);
    String username = getCurrentUserName();
    Email email = share == null ? emailBoxService.getOwnMailboxEmailById(emailId, username)
                                : emailBoxService.getSharedMailboxEmailById(emailId, username, share.delegationId());
    if (email == null) {
      throw new ObjectNotFoundException(notFoundById(emailId, share));
    }
    return toEmailModel(email, true, share);
  }

  /**
   * Retrieve a page of the current user's synced mirror of a folder -- INBOX by
   * default, SENT or ARCHIVE -- of their own mailbox, or of a mailbox shared with them
   * when {@code mailbox} names one (EXO-90555). Supports paging (offset/limit,
   * defaulting to the first 10) and an unread-only filter so the agent triages
   * incrementally instead of pulling the whole mirror at once.
   * <p>
   * A page holds {@value #MAX_LIST_LIMIT} messages at most, whatever limit is asked,
   * and says how many of the folder's messages the mirror holds and whether more
   * remain (EXO-94363); each
   * body is its plain text cut as a thread message's is, get_email_by_id reading
   * one whole.
   * <p>
   * A shared mailbox's folder is listed only when it is in the user's mirror; one that
   * is not is said, never answered with an empty page that would read as "no mail".
   *
   * @param offset how many messages to skip
   * @param limit how many messages to return
   * @param unreadOnly only unread messages
   * @param folder INBOX (default), SENT or ARCHIVE
   * @param mailbox the shared mailbox to list, blank for the user's own
   * @return the page, newest first, with how many of the folder's messages the mirror holds
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public EmailPageModel listEmails(Integer offset,
                                     Integer limit,
                                     Boolean unreadOnly,
                                     String folder,
                                     String mailbox) throws ObjectNotFoundException, IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    String folderName = browsableFolder(folder);
    String folderKey = share == null ? folderName : mirroredFolderOrFail(share, folderName);
    EmailBox emailBox = emailBoxService.getEmailBox(getCurrentUserName(), folderKey);
    List<Email> listed = emailBox.getEmails() == null ? List.of()
                                                      : emailBox.getEmails()
                                                                .stream()
                                                                .filter(email -> !Boolean.TRUE.equals(unreadOnly) || !email.isRead())
                                                                .toList();
    int usedOffset = Math.max(getInteger(offset, DEFAULT_OFFSET), 0);
    int usedLimit = Math.min(Math.max(getInteger(limit, DEFAULT_LIMIT), 1), MAX_LIST_LIMIT);
    List<EmailModel> page = listed.stream()
                                  .skip(usedOffset)
                                  .limit(usedLimit)
                                  .map(email -> withBody(email, share))
                                  .map(email -> withCutBody(toEmailModel(email, false, share)))
                                  .toList();
    return new EmailPageModel(page, usedOffset, usedLimit, listed.size(), usedOffset + page.size() < listed.size());
  }

  /**
   * Cuts a listed message's body as a thread message's is (EXO-94363): ten whole
   * bodies were most of a list's size. The body is cut on a copy of the content,
   * so the model handed on keeps the cut and the content read keeps its whole
   * (already flattened) body.
   *
   * @param model a listed message, its body already plain text
   * @return the same message, its body cut and marked as such when it was longer
   */
  private EmailModel withCutBody(EmailModel model) {
    EmailContent content = model.getContent();
    if (content == null || content.getBody() == null || content.getBody().length() <= THREAD_BODY_MAX_CHARS) {
      return model;
    }
    EmailContent cut = new EmailContent(content.getBody().substring(0, THREAD_BODY_MAX_CHARS) + TRUNCATION_MARKER,
                                        content.getExcerpt(),
                                        content.getAttachments());
    cut.setHtml(content.isHtml());
    cut.setRemoteContentBlocked(content.isRemoteContentBlocked());
    cut.setSecurityWarnings(content.getSecurityWarnings());
    cut.setAuthFailure(content.getAuthFailure());
    cut.setDmarcPassed(content.isDmarcPassed());
    model.setContent(cut);
    return model;
  }

  /**
   * Re-reads one listed row whole, so this tool keeps answering with the message.
   * <p>
   * A list read no longer carries bodies: the mailbox drawer renders one truncated line
   * of the excerpt and never reads them, and carrying every cached message's HTML for it
   * was one of the costs of opening the drawer. This tool did read them, so it fetches
   * the few it is about to return — the page is ten rows by default, and this runs on an
   * agent's triage call rather than on the drawer's hot path, which is the whole point
   * of putting the cost here.
   * <p>
   * A row that cannot be re-read is answered as it was listed rather than failing the
   * call: the agent then sees a message with no body, which is what it would have seen
   * had the row lost its body for any other reason, and the rest of the page still
   * arrives.
   *
   * @param email the listed row
   * @param share the shared mailbox listed, null for the user's own
   * @return the same message read whole, or the listed row if it cannot be re-read
   */
  private Email withBody(Email email, SharedMailboxEntry share) {
    if (email.getId() == null || email.getContent() != null && email.getContent().getBody() != null) {
      return email;
    }
    try {
      String username = getCurrentUserName();
      Email whole = share == null ? emailBoxService.getOwnMailboxEmailById(email.getId(), username)
                                  : emailBoxService.getSharedMailboxEmailById(email.getId(), username, share.delegationId());
      return whole == null ? email : whole;
    } catch (IllegalAccessException e) {
      LOG.debug("Could not re-read email {} whole for the agent listing; answering it as listed", email.getId(), e);
      return email;
    }
  }

  /**
   * Report how many emails in the synced INBOX mirror are unread, out of the total
   * mirrored. Fast triage summary that never returns bodies. For a mailbox shared with
   * the user (EXO-90555), the unread count of its inbox as the user's mirror holds it --
   * the count the mailbox switcher shows, read without reaching any mail server.
   *
   * @param mailbox the shared mailbox to count, blank for the user's own
   * @return the summary
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public String getUnreadCount(String mailbox) throws ObjectNotFoundException, IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    if (share != null) {
      // An inbox not in the mirror yet has no count to give: "0 unread" would be the
      // same "no mail" pretence the listing refuses.
      mirroredFolderOrFail(share, MailFolder.INBOX);
      return String.format("%d unread email(s) in the inbox of %s, shared with you.", share.unreadCount(), ownerOf(share));
    }
    EmailBox emailBox = emailBoxService.getEmailBox(getCurrentUserName());
    List<Email> emails = emailBox.getEmails();
    long total = emails == null ? 0 : emails.size();
    long unread = emails == null ? 0 : emails.stream().filter(email -> !email.isRead()).count();
    return String.format("%d unread email(s) out of %d in the inbox mirror.", unread, total);
  }

  // ---------------------------------------------------------------------------
  // Slice 1 - read / triage (reads without approval, mark read/unread gated)
  // ---------------------------------------------------------------------------

  /**
   * Return the current user's connected mailbox state (address, connector, sync
   * status, webmail url, connected flag). Never exposes the stored password.
   */
  public EmailAccountModel getMyEmailAccount() {
    UserEmailSetting setting = userEmailSettingService.getUserEmailSetting(getCurrentUserName());
    if (setting == null || setting.getEmailConnectorId() == null) {
      throw new IllegalStateException("No email account is connected for the current user");
    }
    String syncStatus = setting.getEmailSyncStatus() != null ? setting.getEmailSyncStatus().name() : null;
    return new EmailAccountModel(setting.getEmailAddress(),
                                 setting.getEmailConnectorName(),
                                 setting.getEmailConnectorWebmailUrl(),
                                 syncStatus,
                                 setting.isConnected());
  }

  /**
   * Pull fresh messages from the IMAP INBOX before triage, then report the
   * resulting sync status and the number of emails now in the local mirror. The user's
   * own mailbox only: a mailbox shared with them is kept in sync by the platform, and a
   * {@code mailbox} argument is refused rather than ignored (EXO-90555).
   *
   * @param mailbox must be blank
   * @return the sync outcome
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public String syncNow(String mailbox) throws IllegalAccessException {
    if (StringUtils.isNotBlank(mailbox)) {
      throw new IllegalArgumentException("sync_now works on your own mailbox only: a mailbox shared with you is kept in sync by the platform. "
          + "Call it without mailbox, or read the shared mailbox directly with list_emails.");
    }
    String username = getCurrentUserName();
    emailBoxService.synchronize(username);
    EmailBox emailBox = emailBoxService.getEmailBox(username);
    SyncStatus status = emailBox.getEmailSyncStatus();
    return String.format("Synchronization finished with status %s. %d email(s) available in the inbox mirror.",
                         status != null ? status.name() : "UNKNOWN",
                         emailBox.getEmails() != null ? emailBox.getEmails().size() : 0);
  }

  /**
   * Search the mail server itself (IMAP SEARCH over the whole folder), not the
   * locally synced mirror, so a message from months ago is found even though the
   * add-on only caches a recent window.
   * <p>
   * Free text matches the subject or the sender, and the other filters narrow by
   * sender, unread state and age. The words are matched against the subject or the body
   * (EXO-91675), the days from {@code since_date} to {@code until_date} both included,
   * and a Message-ID -- the {@code message_id} a draft tool returned -- finds the mail
   * that draft became once sent, in SENT unless a folder is named. The newest matches
   * come back with the total the server found, so the caller can tell how much of the
   * answer it is holding.
   * <p>
   * With no criterion that narrows the search, a blank one counting as none, the newest messages of the
   * folder come back with how many it holds, and the answer says that nothing was
   * searched for (EXO-98432).
   * <p>
   * A hit chains into the other tools by its email_id, which it carries whenever the
   * message is in the local copy, whatever its folder. An IMAP UID is unique only within
   * its own folder, so a hit hands out its mail_remote_id only for the user's own INBOX
   * ({@link #chainableUid}); a hit that is not in the local copy has no email_id and
   * cannot be opened by the other tools, which read that copy.
   *
   * @param query free text matched against the subject or the sender, may be blank
   * @param from text matched against the sender only, may be blank
   * @param unread when {@code true}, only unread messages match
   * @param sinceDays only messages received in the last N days match, null for the
   *          whole history
   * <p>
   * With a {@code mailbox} (EXO-90555), the search reads the user's mirror of that
   * shared mailbox's folder -- the messages its sync brought in, with the same criteria --
   * and a folder that is not in the mirror is said rather than answered as empty.
   *
   * @param folder INBOX (default), SENT or ARCHIVE
   * @param limit how many hits to return, newest first
   * @param mailbox the shared mailbox to search, blank for the user's own
   * @param words text matched against the subject or the body, may be blank
   * @param sinceDate the first day whose messages match, yyyy-MM-dd, may be blank
   * @param untilDate the last day whose messages match, yyyy-MM-dd, may be blank
   * @param messageId the Message-ID of the one mail to find, may be blank
   * @return the newest matching messages and the total number that matched
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when a day is not yyyy-MM-dd
   */
  public EmailSearchResultsModel searchEmails(String query,
                                              String from,
                                              Boolean unread,
                                              Integer sinceDays,
                                              String folder,
                                              Integer limit,
                                              String mailbox,
                                              String words,
                                              String sinceDate,
                                              String untilDate,
                                              String messageId) throws ObjectNotFoundException, IllegalAccessException {
    EmailSearchCriteria criteria = new EmailSearchCriteria();
    criteria.setQuery(query);
    criteria.setFrom(from);
    criteria.setWords(words);
    criteria.setUnreadOnly(Boolean.TRUE.equals(unread));
    criteria.setSinceDays(sinceDays);
    criteria.setAfter(searchDay(sinceDate, "since_date"));
    LocalDate lastDay = searchDay(untilDate, "until_date");
    // The criteria's bound excludes its day; the tool's includes it. The last day of 9999
    // has no four-digit next day to search before, and excludes nothing: no bound.
    criteria.setBefore(lastDay == null || lastDay.getYear() == 9999 && lastDay.getDayOfYear() == lastDay.lengthOfYear() ? null
                                                                                                                : lastDay.plusDays(1));
    criteria.setMessageId(StringUtils.trimToNull(messageId));
    if (criteria.getMessageId() != null && !criteria.getMessageId().contains("@")) {
      // Every Message-ID has an @: anything else is another id, which the server's
      // substring search would match against a whole folder.
      throw new IllegalArgumentException("message_id must be the message_id a draft tool returned, such as <abc@example.com>; "
          + "it is never an email_id or a draft_id.");
    }
    if (!criteria.hasCriterion()) {
      criteria.setNewestWithoutCriterion(true);
    }
    // A draft's message_id names a mail the user sent: SENT unless the caller says otherwise.
    String searchedFolder = StringUtils.isBlank(folder) && criteria.getMessageId() != null ? MailFolder.SENT : folder;
    return searchEmails(criteria, searchedFolder, limit, mailbox);
  }

  /**
   * The search of {@link #searchEmails(String, String, Boolean, Integer, String, Integer,
   * String, String, String, String, String)} once its criteria are built: on the mail
   * server for the user's own mailbox, in the user's mirror for a shared one, the service's
   * refusals said in words a model can act on.
   *
   * @param criteria what to match
   * @param folder INBOX (default), SENT or ARCHIVE
   * @param limit how many hits to return, newest first
   * @param mailbox the shared mailbox to search, blank for the user's own
   * @return the newest matching messages and the total number that matched
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private EmailSearchResultsModel searchEmails(EmailSearchCriteria criteria,
                                               String folder,
                                               Integer limit,
                                               String mailbox) throws ObjectNotFoundException, IllegalAccessException {
    // Resolved before the translation block below: its refusals are already in words.
    SharedMailboxEntry share = sharedMailbox(mailbox);
    String sharedFolderKey = null;
    if (share != null && !MailFolder.isCustom(folder)) {
      sharedFolderKey = mirroredFolderOrFail(share, browsableFolder(folder));
    }
    try {
      // Built-in folder names only: a CUSTOM:<id> key would reach the user's registered
      // folders, which from EXO-90457 include the INBOX of a mailbox somebody else
      // shared with them -- a shared mailbox is named by mailbox, never by a key.
      if (MailFolder.isCustom(folder)) {
        throw new IllegalArgumentException("emailConnector.folder.notBrowsable");
      }
      String folderName = StringUtils.isBlank(folder) ? MailFolder.INBOX : folder.trim().toUpperCase(Locale.ROOT);
      int hitLimit = limit == null ? DEFAULT_SEARCH_LIMIT : limit;
      EmailSearchResultPage page = share == null ? emailBoxService.searchEmails(getCurrentUserName(),
                                                                                criteria,
                                                                                folderName,
                                                                                hitLimit)
                                                 : emailBoxService.searchSharedMailboxMirror(getCurrentUserName(),
                                                                                             sharedFolderKey,
                                                                                             criteria,
                                                                                             hitLimit);
      List<EmailSearchHitModel> hits = page.getResults()
                                           .stream()
                                           .map(result -> new EmailSearchHitModel(share == null && MailFolder.INBOX.equals(result.getFolder())
                                                                                      ? result.getMailRemoteId()
                                                                                      : null,
                                                                                  // The folder's name, never
                                                                                  // a shared folder's key.
                                                                                  share == null ? result.getFolder() : folderName,
                                                                                  result.getSubject(),
                                                                                  result.getSender(),
                                                                                  result.getReceivedDate(),
                                                                                  result.isRead(),
                                                                                  result.isStarred(),
                                                                                  result.isCached(),
                                                                                  result.getEmailId(),
                                                                                  toolValueOf(result.getMessageKind()),
                                                                                  result.getBouncedRecipients()))
                                           .toList();
      return new EmailSearchResultsModel(criteria.hasCriterion() ? null : NO_CRITERION_NOTICE, page.getTotalMatches(), hits);
    } catch (IllegalArgumentException e) {
      // The service answers with a message code, which is the right currency for
      // the REST layer and useless to a model. Say the same thing in words it can
      // act on -- it is the one who has to correct the call.
      //
      // Only a KNOWN code is translated. Map.of rejects a null key, so a message-less
      // IllegalArgumentException would make getOrDefault throw NPE inside this catch
      // and bury the real failure; and an unmapped one is not necessarily the caller's
      // fault -- Long.parseLong on the stored connector id raises NumberFormatException,
      // itself an IllegalArgumentException, whose "For input string: ..." is exactly the
      // internal noise this block exists to keep away from the model.
      String message = SEARCH_MESSAGES.get(e.getMessage());
      if (message == null) {
        throw new IllegalArgumentException("The search could not be run with these arguments. Check query, from, words, unread, sinceDays, since_date, until_date, message_id, folder and limit.",
                                           e);
      }
      throw new IllegalArgumentException(message, e);
    } catch (IllegalStateException e) {
      // NOT the sync-in-progress case: that code (emailConnector.search.syncInProgress)
      // is raised by fetchSearchedEmail, which this tool never calls. Everything
      // searchEmails can raise here is a connect or SEARCH failure -- bad credentials,
      // unreachable server, TLS. Telling the model to retry shortly would have it loop
      // on a call that keeps failing, and report that wrong diagnosis to the user.
      throw new IllegalStateException("The mail server could not be reached or searched. The mailbox connection may be broken; check the mail account settings.",
                                      e);
    }
  }

  /**
   * A day of the search's range, as the model writes it.
   *
   * @param day the day, yyyy-MM-dd, may be blank
   * @param argument the argument's name, for the refusal
   * @return the day, or null when none was given
   * @throws IllegalArgumentException when the text is not a yyyy-MM-dd day, or is one of a
   *           year a search does not take
   */
  private static LocalDate searchDay(String day, String argument) {
    if (StringUtils.isBlank(day)) {
      return null;
    }
    String text = day.trim();
    try {
      if (!SEARCH_DAY.matcher(text).matches()) {
        throw new DateTimeParseException("not yyyy-MM-dd", text, 0);
      }
      LocalDate parsed = LocalDate.parse(text);
      // The service bounds the days it searches by; this says it of the day the model
      // wrote, never of the bound it is turned into (until_date's next day).
      if (parsed.getYear() < EmailBoxService.SEARCH_MIN_YEAR) {
        throw new IllegalArgumentException(argument + " must be a day of a year from 1900 to 9999.");
      }
      return parsed;
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(argument + " must be a day written yyyy-MM-dd, such as 2026-10-21.", e);
    }
  }

  /**
   * Fetch a single email in full, including recipients, content and attachment
   * metadata (plain-text body), named by its {@code email_id} -- in whatever folder of
   * the mailbox named it is (EXO-90555) -- or by the {@code mail_remote_id} of a mail of
   * the user's own INBOX (see {@link #mailOf}).
   *
   * @param mailRemoteId the UID of a mail of the user's own INBOX, or null
   * @param emailId the mail's local id, or null
   * @param mailbox the shared mailbox, blank for the user's own
   * @return the email
   * @throws ObjectNotFoundException if no such email is there, or no such mailbox is
   *           shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public EmailModel getEmailFull(Long mailRemoteId, Long emailId, String mailbox) throws ObjectNotFoundException,
                                                                                  IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    MailRef mail = mailOf(emailId, mailRemoteId, share);
    return toEmailModel(fetch(mail, true, true, true), true, share);
  }

  /**
   * Read a whole conversation at once, oldest message first, so it can be summarised
   * or answered with the history in hand rather than one message at a time.
   * <p>
   * Three things are deliberately left out, and each of them is the difference between
   * a usable answer and an unusable one:
   * <ul>
   * <li>DRAFTS. A conversation can hold a reply the user is still writing, and
   * describing somebody's half-finished sentence back to them is worse than not
   * mentioning it. It is also unstable: the row changes every time they type.</li>
   * <li>Everything but the most recent {@link #THREAD_MAX_MESSAGES} messages. A long
   * thread is mostly its recent turns; the older ones are usually quoted inside them
   * anyway.</li>
   * <li>Most of each body. HTML is flattened to text and cut at
   * {@link #THREAD_BODY_MAX_CHARS} characters, because mail bodies are largely quoted
   * history and signatures — the same sentences, once per message, growing with the
   * thread.</li>
   * </ul>
   * The truncation is marked in the text rather than silent: a reader that cannot see
   * where a message stopped will summarise the missing half with the same confidence
   * as the rest.
   * <p>
   * What each message IS given is its identity: its {@code email_id}, its
   * {@code mail_remote_id} and the folder that UID belongs to (see
   * {@link #toThreadMessageModel}). Both cuts above are then recoverable — a body cut
   * at {@link #THREAD_BODY_MAX_CHARS} is one {@code get_email_by_id} away from being
   * read whole — and a reply can be threaded onto the message it answers rather than
   * onto whatever a subject-and-sender search happens to surface first.
   * <p>
   * Where a thread_id comes from: {@code list_emails}, {@code get_email_by_id} and
   * {@code get_email_full}, which read the local cache and carry the conversation id on
   * every message. NOT {@code search_emails}: a search hit is an envelope the mail
   * server answered with, and a message outside the local sync window has no cached row
   * and therefore no computed conversation id at all. From a hit, chain its
   * {@code mail_remote_id} through {@code get_email_full} first.
   *
   * <p>
   * With a {@code mailbox} (EXO-90555), the conversation as that shared mailbox holds
   * it, and none of the user's own rows; without one, the user's own rows only.
   *
   * @param threadId the conversation id, as carried by every cached email read
   * @param mailbox the shared mailbox, blank for the user's own
   * @return the conversation's real messages, oldest first
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public List<EmailThreadMessageModel> getEmailThread(String threadId, String mailbox) throws ObjectNotFoundException,
                                                                                       IllegalAccessException {
    if (StringUtils.isBlank(threadId)) {
      throw new IllegalArgumentException("thread_id is required: it is carried by every email returned by list_emails, "
          + "get_email_by_id and get_email_full. A search hit does not carry one — fetch it with get_email_full first.");
    }
    SharedMailboxEntry share = sharedMailbox(mailbox);
    List<Email> thread = share == null ? emailBoxService.getThread(threadId, getCurrentUserName())
                                       : emailBoxService.getThread(threadId, getCurrentUserName(), share.folderKey());
    List<Email> messages = thread.stream().filter(email -> StringUtils.isBlank(email.getDraftLocalId())).toList();
    // The most recent ones, and still oldest-first once kept: a conversation read
    // backwards is a conversation nobody can follow.
    if (messages.size() > THREAD_MAX_MESSAGES) {
      messages = messages.subList(messages.size() - THREAD_MAX_MESSAGES, messages.size());
    }
    return messages.stream().map(email -> toThreadMessageModel(email, share)).toList();
  }

  /**
   * List the metadata of a given email's attachments: name, mime type, MIME part path
   * and a ready authenticated download URL served by EmailBoxRest. No attachment bytes
   * ever pass through the tool - the user opens the URL in their own authenticated
   * browser. Empty list if none. The mail is named as {@link #getEmailFull} names it,
   * and the URL names its folder when it is not the user's own INBOX.
   *
   * @param mailRemoteId the UID of a mail of the user's own INBOX, or null
   * @param emailId the mail's local id, or null
   * @param mailbox the shared mailbox, blank for the user's own
   * @return the attachments, empty when none
   * @throws ObjectNotFoundException when the mail is not there, or no such mailbox is
   *           shared with the user
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public List<EmailAttachmentModel> listAttachments(Long mailRemoteId, Long emailId, String mailbox) throws ObjectNotFoundException,
                                                                                                     IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    MailRef mail = mailOf(emailId, mailRemoteId, share);
    Email email = fetch(mail, true, false, false);
    if (email.getContent() == null || email.getContent().getAttachments() == null) {
      return List.of();
    }
    String urlFolder = MailFolder.INBOX.equals(mail.folderKey()) ? null : mail.folderKey();
    return email.getContent()
                .getAttachments()
                .stream()
                .map(attachment -> new EmailAttachmentModel(attachment.getName(),
                                                            attachment.getMimeType(),
                                                            attachment.getAttachmentRemoteId(),
                                                            buildAttachmentDownloadUrl(mail.uid(),
                                                                                       attachment.getAttachmentRemoteId(),
                                                                                       urlFolder)))
                .toList();
  }

  /**
   * Mark one or more emails (by IMAP mailRemoteId) as read, locally and on the
   * IMAP server. Inbox messages only — see {@link #archiveEmail}. Reports the true
   * outcome: emails whose server flag could not be
   * written (message not found on server or IMAP write denied) are counted as
   * failed rather than reported as success.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param emailIds the mails' local ids, all in the inbox of the mailbox named, or null
   * @param mailbox the shared mailbox, blank for the user's own (EXO-90555)
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail or the mailbox is not found
   * @throws IllegalAccessException if the user may not
   */
  public String markRead(List<Long> mailRemoteIds, List<Long> emailIds, String mailbox) throws ObjectNotFoundException,
                                                                                         IllegalAccessException {
    return markReadStatus(mailRemoteIds, emailIds, mailbox, true);
  }

  /**
   * Mark one or more emails (by IMAP mailRemoteId) as unread, locally and on the
   * IMAP server. Inbox messages only — see {@link #archiveEmail}. Reports the true
   * outcome: emails whose server flag could not be
   * written (message not found on server or IMAP write denied) are counted as
   * failed rather than reported as success.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param emailIds the mails' local ids, all in the inbox of the mailbox named, or null
   * @param mailbox the shared mailbox, blank for the user's own (EXO-90555)
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail or the mailbox is not found
   * @throws IllegalAccessException if the user may not
   */
  public String markUnread(List<Long> mailRemoteIds, List<Long> emailIds, String mailbox) throws ObjectNotFoundException,
                                                                                           IllegalAccessException {
    return markReadStatus(mailRemoteIds, emailIds, mailbox, false);
  }

  /**
   * Marks messages of the inbox of the mailbox named read or unread -- the user's own,
   * or a shared one (EXO-90555), where the service checks the user may keep read state
   * there before touching anything.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param emailIds the mails' local ids, or null
   * @param mailbox the shared mailbox, blank for the user's own
   * @param read the state to set
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail or the mailbox is not found
   * @throws IllegalAccessException if the user may not
   */
  private String markReadStatus(List<Long> mailRemoteIds,
                                List<Long> emailIds,
                                String mailbox,
                                boolean read) throws ObjectNotFoundException, IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    List<Long> uids = inboxUidsOf(emailIds, mailRemoteIds, share);
    int total = uids.size();
    int failed;
    try {
      failed = emailBoxService.updateEmailReadStatus(uids, getCurrentUserName(), inboxOf(share), read, true);
    } catch (MailboxRightMissingException | DelegationRevokedException e) {
      throw refusedIn(share, "change the read state of its mail", e);
    }
    return buildReadStatusMessage(total, failed, read ? "read" : "unread") + inMailbox(share);
  }

  // ---------------------------------------------------------------------------
  // Slice 2 - compose (approval-gated, outward facing, irreversible)
  // ---------------------------------------------------------------------------

  /**
   * Send a brand new email over real SMTP (also copied to the Sent folder).
   * Body is HTML. Optional cc/bcc recipients. Attachments are NOT supported by the
   * backing service. From a mailbox shared with the user (EXO-90555), a copy is filed
   * in the owner's Sent where the share allows it -- the answer names the owner and says
   * which. The mail goes out in the user's own name, from their own address, unless
   * {@code identity} names the owner (EXO-90585, {@link #sendModeOf}): then in the
   * owner's name, on her behalf or as her, when her consent on the share allows it.
   *
   * @param to the recipients
   * @param subject the subject
   * @param bodyHtml the HTML body
   * @param cc the copied recipients
   * @param bcc the blind-copied recipients
   * @param mailbox the shared mailbox the mail is sent from, blank for the user's own
   * @param identity in whose name the mail leaves: {@value #IDENTITY_ME} or blank for
   *          the user's own, {@value #IDENTITY_OWNER_ON_BEHALF} or {@value #IDENTITY_OWNER}
   *          for the owner of {@code mailbox}
   * @param requestReadReceipt whether the mail asks its recipients for a read receipt
   *          (EXO-93774); null follows the user's own setting, as the composer does. A
   *          mail in the owner's name never asks for one.
   * @return the outcome, in words
   * @throws ObjectNotFoundException when no such mailbox is shared with the user
   * @throws IllegalAccessException if the user may not send, or not in the owner's name
   * @throws IllegalArgumentException when {@code identity} is not one of its words, names
   *           the owner with no mailbox, or cannot be used now; nothing was sent
   */
  public String sendEmail(List<String> to,
                          String subject,
                          String bodyHtml,
                          List<String> cc,
                          List<String> bcc,
                          String mailbox,
                          String identity,
                          Boolean requestReadReceipt) throws ObjectNotFoundException, IllegalAccessException {
    if (to == null || to.stream().filter(StringUtils::isNotBlank).findAny().isEmpty()) {
      throw new IllegalArgumentException("At least one recipient is required in 'to'");
    }
    Email email = new Email();
    email.setSubject(subject);
    email.setContent(buildHtmlContent(bodyHtml));
    email.setTo(toRecipients(to));
    email.setCc(toRecipients(cc));
    email.setBcc(toRecipients(bcc));
    SharedMailboxEntry share = sharedMailbox(mailbox);
    SendMode mode = sendModeOf(identity, share);
    String username = getCurrentUserName();
    boolean readReceipt = mode == null && (requestReadReceipt != null ? requestReadReceipt.booleanValue()
                                                                      : readReceiptService.getSettings(username)
                                                                                          .isRequestByDefault());
    email.setReadReceiptRequested(readReceipt);
    String copy = send(email, username, share, mode);
    return String.format("Email sent to %s with subject \"%s\"%s.%s%s",
                         String.join(", ", to),
                         subject,
                         fromMailbox(share, mode),
                         readReceiptPhrase(readReceipt, requestReadReceipt, mode),
                         copy);
  }

  /**
   * What the answer says about the read receipt: asked, or not asked although the
   * agent asked for one, because a mail in the owner's name never asks.
   *
   * @param asked whether the mail asks for one
   * @param requested what the agent passed, null for nothing
   * @param mode the owner's-name shape, null for the user's own name
   * @return the sentence, with its leading space, or empty
   */
  static String readReceiptPhrase(boolean asked, Boolean requested, SendMode mode) {
    if (asked) {
      return " It asks for a read receipt.";
    }
    if (mode != null && Boolean.TRUE.equals(requested)) {
      return " It does not ask for a read receipt: a mail in the owner's name never does.";
    }
    return "";
  }

  /**
   * Reply to the sender of an existing email (by IMAP mailRemoteId). Threads the
   * reply by copying the original Message-ID into In-Reply-To/References. With a
   * {@code mailbox} (EXO-90555), the original is read in that shared mailbox's inbox
   * and the reply is sent from it, in the name {@code identity} names, as
   * {@link #sendEmail} does.
   *
   * The original is named by its {@code email_id} -- in any folder of the mailbox
   * named, Sent and Archive included -- or by the UID of a mail of the user's own INBOX
   * ({@link #mailOf}).
   * <p>
   * The recipient is worked out from the original, never taken from the caller: it is
   * the original's sender. {@code to} is what the agent read off that mail, passed so
   * that the approval the user answers -- shown from the tool's arguments before the
   * tool runs -- names who the reply goes to (EXO-90592). It must name that same
   * recipient ({@link #requireSameRecipients}); any other is refused and nothing is
   * sent, so an approved card never widens nor redirects the reply. What goes out is
   * the recipient worked out here, whatever spelling {@code to} used.
   *
   * @param mailRemoteId the UID of a mail of the user's own INBOX, or null
   * @param bodyHtml the HTML body
   * @param mailbox the shared mailbox, blank for the user's own
   * @param emailId the original's local id, or null
   * @param to the recipient the agent read off the original: its sender's address
   * @param identity in whose name the reply leaves, as {@link #sendEmail} takes it
   * @return the outcome, in words
   * @throws ObjectNotFoundException when the original or the mailbox is not found
   * @throws IllegalAccessException if the user may not send, or not in the owner's name
   * @throws IllegalArgumentException when {@code to} is not the original's sender, or
   *           {@code identity} cannot be used; nothing was sent
   */
  public String replyEmail(Long mailRemoteId,
                           String bodyHtml,
                           String mailbox,
                           Long emailId,
                           List<String> to,
                           String identity) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    SharedMailboxEntry share = sharedMailbox(mailbox);
    SendMode mode = sendModeOf(identity, share);
    Email original = fetch(mailOf(emailId, mailRemoteId, share), false, true, false);
    Email reply = buildReplyShell(original, bodyHtml);
    reply.setTo(senderAsRecipients(original));
    requireSameRecipients("to", to, reply.getTo(), Set.of());
    String copy = send(reply, username, share, mode);
    return String.format("Reply sent to %s%s.%s", senderAddress(original), fromMailbox(share, mode), copy);
  }

  /**
   * Reply to everyone on an existing email (by IMAP mailRemoteId): To = original
   * sender, Cc = original To + Cc minus the current user's own address. With a
   * {@code mailbox} (EXO-90555), the original is read in that shared mailbox's inbox,
   * the reply is sent from it, and the owner's address is left out of the Cc too: the
   * owner is the mailbox the reply is sent from, and gets their copy in their Sent. So
   * it is in the owner's name too ({@code identity}, EXO-90585): a reply as the owner
   * never copies the owner.
   *
   * The original is named as {@link #replyEmail} names it.
   * <p>
   * {@code to} and {@code cc} are what the agent read off the original, passed so that
   * the approval card names every recipient (EXO-90592). They must name the same
   * addresses as the ones worked out here -- To and Cc each, as sets -- or the reply is
   * refused and nothing is sent ({@link #requireSameRecipients}). The two addresses the
   * Cc rule leaves out -- the user's own, and in a shared mailbox its owner's -- are
   * tolerated in {@code cc} and still left out: they are the sending side, the agent
   * copying the original's To verbatim lists them, and tolerating them can neither
   * widen nor redirect the reply, since what goes out is the list worked out here.
   *
   * @param mailRemoteId the UID of a mail of the user's own INBOX, or null
   * @param bodyHtml the HTML body
   * @param mailbox the shared mailbox, blank for the user's own
   * @param emailId the original's local id, or null
   * @param to the recipient the agent read off the original: its sender's address
   * @param cc the copied recipients the agent read off the original: its To and Cc
   * @param identity in whose name the reply leaves, as {@link #sendEmail} takes it
   * @return the outcome, in words
   * @throws ObjectNotFoundException when the original or the mailbox is not found
   * @throws IllegalAccessException if the user may not send, or not in the owner's name
   * @throws IllegalArgumentException when {@code to} or {@code cc} is not what the
   *           original gives, or {@code identity} cannot be used; nothing was sent
   */
  public String replyAll(Long mailRemoteId,
                         String bodyHtml,
                         String mailbox,
                         Long emailId,
                         List<String> to,
                         List<String> cc,
                         String identity) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    SharedMailboxEntry share = sharedMailbox(mailbox);
    SendMode mode = sendModeOf(identity, share);
    Email original = fetch(mailOf(emailId, mailRemoteId, share), false, true, false);
    Email reply = buildReplyShell(original, bodyHtml);
    reply.setTo(senderAsRecipients(original));
    String selfAddress = userEmailSettingService.getUserEmailSetting(username).getEmailAddress();
    List<EmailRecipient> ccRecipients = new ArrayList<>();
    addRecipientsExcluding(ccRecipients, original.getTo(), selfAddress);
    addRecipientsExcluding(ccRecipients, original.getCc(), selfAddress);
    if (share != null) {
      ccRecipients.removeIf(recipient -> sameAddress(recipient.getAddress(), share.ownerMailbox()));
    }
    reply.setCc(ccRecipients);
    requireSameRecipients("to", to, reply.getTo(), Set.of());
    requireSameRecipients("cc", cc, ccRecipients, leftOutOfCc(selfAddress, share));
    String copy = send(reply, username, share, mode);
    return String.format("Reply-all sent to %s%s.%s", senderAddress(original), fromMailbox(share, mode), copy);
  }

  /**
   * Forward an existing email (by IMAP mailRemoteId) to brand new recipients. The
   * subject is prefixed with "Fwd:" and the original message is quoted below the
   * optional new note. Attachments are NOT carried over (the backing service cannot
   * attach files). With a {@code mailbox} (EXO-90555), the original is read in that
   * shared mailbox's inbox and the forward is sent from it, in the name {@code identity}
   * names, as {@link #sendEmail} does.
   *
   * The original is named as {@link #replyEmail} names it.
   *
   * @param mailRemoteId the UID of a mail of the user's own INBOX, or null
   * @param to the recipients
   * @param bodyHtml the note above the forwarded message
   * @param cc the copied recipients
   * @param mailbox the shared mailbox, blank for the user's own
   * @param emailId the original's local id, or null
   * @param identity in whose name the forward leaves, as {@link #sendEmail} takes it
   * @return the outcome, in words
   * @throws ObjectNotFoundException when the original is not there, or no such mailbox
   *           is shared with the user
   * @throws IllegalAccessException if the user may not send, or not in the owner's name
   * @throws IllegalArgumentException when {@code identity} cannot be used; nothing was
   *           sent
   */
  public String forwardEmail(Long mailRemoteId,
                             List<String> to,
                             String bodyHtml,
                             List<String> cc,
                             String mailbox,
                             Long emailId,
                             String identity) throws ObjectNotFoundException, IllegalAccessException {
    if (to == null || to.stream().filter(StringUtils::isNotBlank).findAny().isEmpty()) {
      throw new IllegalArgumentException("At least one recipient is required in 'to'");
    }
    String username = getCurrentUserName();
    SharedMailboxEntry share = sharedMailbox(mailbox);
    SendMode mode = sendModeOf(identity, share);
    Email original = fetch(mailOf(emailId, mailRemoteId, share), false, true, false);
    Email forward = new Email();
    String subject = original.getSubject() == null ? "" : original.getSubject();
    forward.setSubject(StringUtils.startsWithIgnoreCase(subject, "Fwd:") ? subject : "Fwd: " + subject);
    forward.setContent(buildHtmlContent(buildForwardBody(original, bodyHtml)));
    forward.setTo(toRecipients(to));
    forward.setCc(toRecipients(cc));
    String copy = send(forward, username, share, mode);
    return String.format("Email forwarded to %s with subject \"%s\"%s.%s",
                         String.join(", ", to),
                         forward.getSubject(),
                         fromMailbox(share, mode),
                         copy);
  }

  // ---------------------------------------------------------------------------
  // Drafts (EXO-91674) - prepared here, reviewed and sent by the user
  // ---------------------------------------------------------------------------

  /**
   * Prepare an email as a draft of the user's own mailbox, where the Email app shows it
   * like any other draft: the user reviews it, edits it by hand and sends it, or lets
   * {@link #sendEmailDraft} send it. It runs without approval because nothing leaves the
   * mailbox: not the mail, and not a request from the user's browser either -- the body
   * carries text, formatting and links, is refused when it shows an image, and is cleaned
   * as a received mail is, so it fetches nothing -- but what the user's own signature
   * shows, which is added as it is, as the composer adds it (a draft is shown to its owner
   * uncleaned, as their own text). The same rule holds when update_email_draft changes it,
   * the user's current signature kept as it is, so a draft written here can be changed
   * here -- unless the user has since changed their signature, or saved the draft in the
   * Email app, and the signature in it shows an image other than its logo: that body is
   * then the user's to change.
   * <p>
   * With {@code email_id}, the draft is a reply to that mail: it is filed in the mail's
   * conversation and, once sent, carries the In-Reply-To and References headers that
   * keep it there (the service settles them at the first save from the parent's
   * Message-ID). Its subject defaults to the mail's, prefixed "Re:", and its recipient
   * to the mail's sender.
   * <p>
   * The user's signature is added under the body, as the composer adds it, unless
   * {@code add_signature} is false or the user turned their signature off.
   * <p>
   * With {@code document_ids}, documents of the user's Documents, or of a space's, are
   * attached to the draft as files, read with the user's own rights (see
   * {@link EmailBoxService#addDocumentAttachments}): a document that is not attached is
   * named in {@code refused_documents} with the reason, and the draft is saved with the
   * others -- with the ones attached before a write that failed, when one does.
   *
   * @param to the recipients; for a reply draft, defaults to the original's sender
   * @param subject the subject; for a reply draft, defaults to "Re: " and the original's
   * @param bodyHtml the HTML body
   * @param cc the copied recipients
   * @param bcc the blind-copied recipients
   * @param emailId the local id of the mail the draft answers, or null for a new mail
   * @param addSignature whether to add the user's signature; null means yes
   * @param documentIds the ids of documents to attach, as Documents gives them
   * @return the draft as stored, with its draft_id, the Message-ID it will be sent with,
   *         its files and the documents that were not attached
   * @throws ObjectNotFoundException when {@code email_id} names no mail of the mailbox
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the draft would have no recipient, an entry is
   *           not a bare address, the body shows an image or loads remote content, or
   *           more than 20 documents are named
   */
  public EmailDraftModel createEmailDraft(List<String> to,
                                          String subject,
                                          String bodyHtml,
                                          List<String> cc,
                                          List<String> bcc,
                                          Long emailId,
                                          Boolean addSignature,
                                          List<String> documentIds) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    requireDraftAddresses(to, cc, bcc);
    requireDraftDocuments(documentIds);
    Email draft = new Email();
    if (emailId != null) {
      Email original = fetch(mailOf(emailId, null, null), false, true, false);
      Email shell = buildReplyShell(original, bodyHtml);
      draft.setMailHeaderId(shell.getMailHeaderId());
      draft.setSubject(StringUtils.isBlank(subject) ? shell.getSubject() : subject);
      draft.setTo(isEmpty(to) ? senderAsRecipients(original) : toRecipients(to));
    } else {
      if (isEmpty(to)) {
        throw new IllegalArgumentException("At least one recipient is required in 'to': nothing was saved.");
      }
      draft.setSubject(StringUtils.defaultString(subject));
      draft.setTo(toRecipients(to));
    }
    draft.setCc(toRecipients(cc));
    draft.setBcc(toRecipients(bcc));
    if (showsImages(bodyHtml)) {
      throw new IllegalArgumentException("body_html shows images: a draft written here carries text, formatting and links, "
          + "and the user adds pictures in the Email app. Nothing was saved.");
    }
    String body = cleanDraftHtml(bodyHtml);
    draft.setContent(buildHtmlContent(Boolean.FALSE.equals(addSignature) ? body : withSignature(body, username)));
    Email saved = emailBoxService.saveDraft(draft, username, true);
    if (saved == null) {
      throw new IllegalStateException("The draft could not be saved: nothing was created.");
    }
    return withDocuments(saved, username, documentIds);
  }

  /**
   * Change a draft of the user's own mailbox, read as it is stored now: the fields given
   * replace the stored ones, the others keep what the draft says -- the user's own edits
   * in the Email app included. A list given empty clears it; {@code to} cannot be
   * cleared. The draft's conversation and Message-ID never change.
   * <p>
   * {@code document_ids} adds documents to the files the draft already carries, as
   * create_email_draft attaches them; a document that is not attached is named in
   * {@code refused_documents}.
   *
   * @param draftId the draft's id, as create_email_draft or list_email_drafts gave it
   * @param to the new recipients, or null to keep them
   * @param subject the new subject, or null to keep it
   * @param bodyHtml the new HTML body, replacing the whole body, or null to keep it
   * @param cc the new copied recipients, or null to keep them
   * @param bcc the new blind-copied recipients, or null to keep them
   * @param revision the draft's revision as it was read: a draft saved since -- in the
   *          Email app, say -- is refused rather than written over
   * @param documentIds the ids of documents to add to the draft's files
   * @return the draft as stored after the change
   * @throws ObjectNotFoundException when the user has no such draft
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when {@code revision} is missing or the draft changed
   *           since, the draft is scheduled, was written in a shared mailbox, or would have
   *           no recipient, the body loads remote content, or more than 20 documents are
   *           named
   */
  public EmailDraftModel updateEmailDraft(String draftId,
                                          List<String> to,
                                          String subject,
                                          String bodyHtml,
                                          List<String> cc,
                                          List<String> bcc,
                                          Long revision,
                                          List<String> documentIds) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    requireDraftAddresses(to, cc, bcc);
    requireDraftDocuments(documentIds);
    if (revision == null) {
      throw new IllegalArgumentException("revision is required: read the draft with list_email_drafts and pass its revision. "
          + "Nothing was changed.");
    }
    String body = bodyHtml == null ? null : cleanDraftBody(bodyHtml, username);
    Email stored = ownDraft(draftId, username, "changed");
    if (!revision.equals(stored.getDraftRevision())) {
      throw changedMeanwhile(draftId);
    }
    if (to != null && isEmpty(to)) {
      throw new IllegalArgumentException("'to' cannot be emptied: a draft keeps at least one recipient. Nothing was changed.");
    }
    Email draft = new Email();
    draft.setDraftLocalId(stored.getDraftLocalId());
    draft.setSubject(subject == null ? stored.getSubject() : subject);
    draft.setContent(body == null ? stored.getContent() : buildHtmlContent(body));
    draft.setTo(to == null ? stored.getTo() : toRecipients(to));
    draft.setCc(cc == null ? stored.getCc() : toRecipients(cc));
    draft.setBcc(bcc == null ? stored.getBcc() : toRecipients(bcc));
    draft.setReadReceiptRequested(stored.isReadReceiptRequested());
    // The revision after the one read: if the Email app saves the draft meanwhile, the
    // row has reached it and this write is dropped rather than putting back the fields
    // read before the user's edit.
    draft.setDraftRevision((stored.getDraftRevision() == null ? 0L : stored.getDraftRevision()) + 1);
    Email saved;
    try {
      saved = emailBoxService.saveDraft(draft, username, true);
    } catch (ScheduledSendConflictException e) {
      throw scheduledDraftRefusal(draftId, "changed");
    }
    if (saved == null) {
      throw new ObjectNotFoundException(draftNotFound(draftId));
    }
    if (!holds(saved, draft)) {
      throw changedMeanwhile(draftId);
    }
    return withDocuments(saved, username, documentIds);
  }

  /**
   * The drafts of the user's own mailbox, most recently changed first, as the Email
   * app's Drafts folder lists them -- scheduled drafts, which the app shows apart, and
   * drafts written in a mailbox shared with the user excepted.
   *
   * @param subject keeps the drafts whose subject contains it, ignoring case
   * @param recipient keeps the drafts with an address containing it in to, cc or bcc
   * @param sinceDays keeps the drafts changed in the last N days
   * @param limit how many to return (default 20, at most 100)
   * @param withHtml whether each draft carries its whole HTML body, to change it with
   *          update_email_draft; null means no
   * @return the drafts
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public List<EmailDraftModel> listEmailDrafts(String subject,
                                               String recipient,
                                               Integer sinceDays,
                                               Integer limit,
                                               Boolean withHtml) throws IllegalAccessException {
    if (sinceDays != null && sinceDays < 1) {
      throw new IllegalArgumentException("since_days must be 1 or more.");
    }
    String username = getCurrentUserName();
    EmailBox box = emailBoxService.getEmailBox(username, MailFolder.DRAFTS);
    List<Email> drafts = box == null || box.getEmails() == null ? List.of() : box.getEmails();
    long since = sinceDays == null ? 0L : System.currentTimeMillis() - TimeUnit.DAYS.toMillis(sinceDays);
    String recipientNeedle = StringUtils.lowerCase(StringUtils.trimToNull(recipient));
    int max = Math.min(Math.max(getInteger(limit, DEFAULT_DRAFTS_LIMIT), 1), MAX_DRAFTS_LIMIT);
    return drafts.stream()
                 .filter(draft -> StringUtils.isNotBlank(draft.getDraftLocalId()) && draft.getSendDelegationId() == null)
                 .filter(draft -> StringUtils.isBlank(subject) || StringUtils.containsIgnoreCase(draft.getSubject(), subject.trim()))
                 .filter(draft -> recipientNeedle == null || draftAddresses(draft).stream().anyMatch(address -> address.contains(recipientNeedle)))
                 .filter(draft -> since == 0L || lastModified(draft) != null && lastModified(draft).getTime() >= since)
                 .sorted(Comparator.comparing(EmailMcpTool::lastModified, Comparator.nullsLast(Comparator.reverseOrder())))
                 .limit(max)
                 .map(draft -> toDraftModel(draft, Boolean.TRUE.equals(withHtml)))
                 .toList();
  }

  /**
   * Send a draft of the user's own mailbox as it is stored at this moment -- the user's
   * edits in the Email app included, never the version this toolset first wrote. The
   * sent mail keeps the draft's Message-ID and, for a reply draft, its conversation.
   * <p>
   * The approval card is drawn from the arguments, so they must say what goes out:
   * {@code to}, {@code cc}, {@code bcc}, {@code subject} and {@code attachments} must be
   * the draft's own, as list_email_drafts reads them now -- the files included, since a
   * draft may carry documents an assistant attached (EXO-91676). If the user changed any
   * of them since, nothing is sent and the call must be made again with the draft read
   * anew.
   *
   * @param draftId the draft's id
   * @param to the draft's recipients, as read
   * @param subject the draft's subject, as read
   * @param cc the draft's copied recipients, as read
   * @param bcc the draft's blind-copied recipients, as read
   * @param attachments the names of the draft's files, as read; null or empty for a draft
   *          carrying none
   * @return the outcome, in words, with the sent mail's message_id and thread_id
   * @throws ObjectNotFoundException when the user has no such draft
   * @throws IllegalAccessException if the user may not send
   * @throws IllegalArgumentException when the arguments are not what the draft says, or
   *           the draft is scheduled, is being sent, or was written in a shared mailbox;
   *           nothing was sent
   */
  public String sendEmailDraft(String draftId,
                               List<String> to,
                               String subject,
                               List<String> cc,
                               List<String> bcc,
                               List<String> attachments) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    Email stored = ownDraft(draftId, username, "sent");
    requireDraftSays(stored, to, cc, bcc, subject, "sent");
    requireDraftFiles(stored, attachments);
    Email sent;
    try {
      // Checked again under the draft's lock on the row that goes out: the user may
      // edit it in the Email app between the check above and the send.
      sent = emailBoxService.sendDraftAsStored(stored.getDraftLocalId(),
                                               username,
                                               row -> {
                                                 requireActionable(row, draftId, "sent");
                                                 requireDraftSays(row, to, cc, bcc, subject, "sent");
                                                 requireDraftFiles(row, attachments);
                                               });
    } catch (ScheduledSendConflictException e) {
      throw scheduledDraftRefusal(draftId, "sent");
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(draftNotFound(draftId));
    } catch (IllegalArgumentException e) {
      if ("emailConnector.drafts.send.alreadyInFlight".equals(e.getMessage())) {
        throw new IllegalArgumentException(String.format("Draft %s is already being sent: nothing more was sent.", draftId));
      }
      if ("emailConnector.drafts.send.recipientMandatory".equals(e.getMessage())) {
        throw new IllegalArgumentException(String.format("Draft %s has no recipient: add one with update_email_draft, then send it. "
            + "Nothing was sent.", draftId));
      }
      throw e;
    }
    return String.format("Draft sent to %s with subject \"%s\". message_id: %s, thread_id: %s.",
                         String.join(", ", addressesOf(sent.getTo())),
                         StringUtils.defaultString(sent.getSubject()),
                         StringUtils.defaultString(sent.getMailHeaderId()),
                         StringUtils.defaultString(sent.getThreadId()));
  }

  /**
   * Delete a draft of the user's own mailbox, here and in the mail server's Drafts
   * folder. {@code subject} and {@code to} must be the draft's, so the approval card names
   * the draft it deletes -- two reply drafts often share a subject.
   *
   * @param draftId the draft's id
   * @param subject the draft's subject, as read
   * @param to the draft's recipients, as read
   * @return the outcome, in words
   * @throws ObjectNotFoundException when the user has no such draft
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the subject or the recipients are not the
   *           draft's, or the draft is scheduled or was written in a shared mailbox;
   *           nothing was deleted
   */
  public String deleteEmailDraft(String draftId,
                                 String subject,
                                 List<String> to) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    requireBareRecipients(to);
    Email stored = ownDraft(draftId, username, DELETED);
    requireSameDraft(stored, subject, to);
    boolean deleted;
    try {
      // Checked again under the draft's lock on the row about to go: the user may edit
      // or schedule it in the Email app in between, and deleting a scheduled draft would
      // cancel their schedule.
      deleted = emailBoxService.deleteDraft(stored.getDraftLocalId(), username, row -> {
        requireActionable(row, draftId, DELETED);
        requireSameDraft(row, subject, to);
      });
    } catch (ScheduledSendConflictException e) {
      throw scheduledDraftRefusal(draftId, DELETED);
    }
    if (!deleted) {
      throw new ObjectNotFoundException(draftNotFound(draftId));
    }
    return String.format("Draft \"%s\" deleted.", StringUtils.defaultString(stored.getSubject()));
  }

  // ---------------------------------------------------------------------------
  // Scheduled send (EXO-91996)
  // ---------------------------------------------------------------------------

  /**
   * Schedule a draft of the user's own mailbox to be sent at a date and time, as the
   * Email app's "Schedule send" does: it leaves the Drafts folder for the Scheduled view,
   * where the user can change or cancel it, and it is sent once, at that time, as it
   * says then. It is scheduled as it is stored at this moment, the user's edits in the
   * Email app included.
   * <p>
   * The approval card is drawn from the arguments, so they must say what will go out:
   * {@code to}, {@code cc}, {@code bcc} and {@code subject} must be the draft's own, as
   * list_email_drafts reads them now. If the user changed any of them since, nothing is
   * scheduled and the call must be made again with the draft read anew.
   *
   * @param draftId the draft's id
   * @param sendAt when to send it, a local date and time in {@code timeZone}, such as
   *          2026-10-23T08:30
   * @param timeZone the IANA time zone {@code sendAt} is in; blank for the user's own
   * @param to the draft's recipients, as read
   * @param subject the draft's subject, as read
   * @param cc the draft's copied recipients, as read
   * @param bcc the draft's blind-copied recipients, as read
   * @return the scheduled mail, with the time it is sent at in its time zone and in UTC
   * @throws ObjectNotFoundException when the user has no such draft
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the arguments are not what the draft says, the
   *           time cannot be read, is too soon or too far, the draft is already scheduled
   *           or was written in a shared mailbox, or the user has as many scheduled mails
   *           as allowed; nothing was scheduled
   */
  public ScheduledEmailModel scheduleEmailDraft(String draftId,
                                                String sendAt,
                                                String timeZone,
                                                List<String> to,
                                                String subject,
                                                List<String> cc,
                                                List<String> bcc) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    Email stored = ownDraft(draftId, username, SCHEDULED);
    requireDraftSays(stored, to, cc, bcc, subject, SCHEDULED);
    ZoneId zone = zoneOf(timeZone, username, null, SCHEDULED);
    long instant = instantOf(sendAt, zone, SCHEDULED);
    ScheduledEmail scheduled;
    try {
      // Checked again under the draft's lock on the row that is scheduled: the user may
      // edit it in the Email app between the check above and the schedule.
      scheduled = emailScheduledSendService.scheduleAsStored(stored.getDraftLocalId(), instant, zone.getId(), username, row -> {
        requireActionable(row, draftId, SCHEDULED);
        requireDraftSays(row, to, cc, bcc, subject, SCHEDULED);
      });
    } catch (ScheduledSendConflictException e) {
      if (ScheduledSendConflictException.SENDING.equals(e.getMessage())) {
        throw new IllegalArgumentException(String.format("Draft %s is being sent right now, so it cannot be scheduled. Nothing was "
            + "done.", draftId), e);
      }
      throw scheduledDraftRefusal(draftId, SCHEDULED);
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(draftNotFound(draftId));
    } catch (IllegalArgumentException e) {
      throw scheduleRefusal(e, draftId, SCHEDULED);
    } catch (IllegalStateException e) {
      if ("emailConnector.scheduled.serverCopyRemains".equals(e.getMessage())) {
        throw new IllegalStateException(String.format("Draft %s was not scheduled: its copy in the mail server's Drafts folder could "
            + "not be removed, and another mail client could have sent it. Try again later.", draftId), e);
      }
      throw e;
    }
    return toScheduledModel(scheduled);
  }

  /**
   * The mails of the user's Scheduled view, soonest first, as the Email app lists them:
   * those waiting to be sent, and those that failed or whose sending could not be
   * confirmed, which stay there until the user acts on them.
   *
   * @param limit how many to return (default 20, at most 100)
   * @param offset how many to skip, a multiple of {@code limit}; default 0
   * @return the scheduled mails
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public List<ScheduledEmailModel> listScheduledEmails(Integer limit, Integer offset) throws IllegalAccessException {
    int max = Math.min(Math.max(getInteger(limit, DEFAULT_DRAFTS_LIMIT), 1), MAX_DRAFTS_LIMIT);
    int skip = Math.max(getInteger(offset, 0), 0);
    return emailScheduledSendService.getScheduledEmails(getCurrentUserName(), skip, max)
                                    .stream()
                                    .map(this::toScheduledModel)
                                    .toList();
  }

  /**
   * Change when a scheduled mail of the user is sent. Only a mail waiting to be sent, or
   * one that failed, can be given a new time. {@code subject} and {@code to} must be the
   * mail's, as list_scheduled_emails reads them now, so the approval card names the mail.
   *
   * @param draftId the scheduled mail's draft_id
   * @param sendAt the new time, a local date and time in {@code timeZone}
   * @param timeZone the IANA time zone {@code sendAt} is in; blank for the user's own, or
   *          the mail's when the user's is not known
   * @param subject the mail's subject, as read
   * @param to the mail's recipients, as read
   * @return the scheduled mail as it now stands
   * @throws ObjectNotFoundException when the user has no such scheduled mail
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the subject or recipients are not the mail's,
   *           the time cannot be read or is too soon or too far, or the mail is being
   *           sent, was sent or may have been sent; nothing was changed
   */
  public ScheduledEmailModel rescheduleEmail(String draftId,
                                             String sendAt,
                                             String timeZone,
                                             String subject,
                                             List<String> to) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    ScheduledEmail current = scheduledEmail(draftId, username);
    requireSameScheduledEmail(current, subject, to, RESCHEDULED);
    ZoneId zone = zoneOf(timeZone, username, current.getTimeZone(), RESCHEDULED);
    long instant = instantOf(sendAt, zone, RESCHEDULED);
    try {
      // Checked again on the mail as it stands once the change is written: the user may
      // edit it in the Email app between the check above and the change, and a refusal
      // there undoes the change.
      return toScheduledModel(emailScheduledSendService.reschedule(current.getDraftLocalId(),
                                                                   instant,
                                                                   zone.getId(),
                                                                   username,
                                                                   mail -> requireSameScheduledEmail(mail, subject, to, RESCHEDULED)));
    } catch (ScheduledSendConflictException e) {
      throw scheduledStateRefusal(e, draftId, RESCHEDULED);
    } catch (PessimisticLockingFailureException e) {
      throw beingEditedRefusal(e, draftId, RESCHEDULED);
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(scheduledNotFound(draftId));
    } catch (IllegalArgumentException e) {
      throw scheduleRefusal(e, draftId, RESCHEDULED);
    }
  }

  /**
   * Cancel a scheduled mail of the user: it is not sent, and goes back to the Drafts
   * folder as it is. {@code subject} and {@code to} must be the mail's, as
   * list_scheduled_emails reads them now, so the approval card names the mail.
   *
   * @param draftId the scheduled mail's draft_id
   * @param subject the mail's subject, as read
   * @param to the mail's recipients, as read
   * @return the outcome, in words
   * @throws ObjectNotFoundException when the user has no such scheduled mail
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the subject or recipients are not the mail's,
   *           or the mail is being sent or was sent; nothing was cancelled
   */
  public String cancelScheduledEmail(String draftId, String subject, List<String> to) throws ObjectNotFoundException,
                                                                                     IllegalAccessException {
    String username = getCurrentUserName();
    ScheduledEmail current = scheduledEmail(draftId, username);
    requireSameScheduledEmail(current, subject, to, CANCELLED);
    try {
      // Checked again on the mail as it stands once the change is written, as reschedule
      // does.
      current = emailScheduledSendService.cancel(current.getDraftLocalId(),
                                                 username,
                                                 mail -> requireSameScheduledEmail(mail, subject, to, CANCELLED));
    } catch (ScheduledSendConflictException e) {
      throw scheduledStateRefusal(e, draftId, CANCELLED);
    } catch (PessimisticLockingFailureException e) {
      throw beingEditedRefusal(e, draftId, CANCELLED);
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(scheduledNotFound(draftId));
    }
    if (current.getStatus() == ScheduledSendStatus.UNCERTAIN) {
      // The Email app's "move it to Drafts" of a mail whose sending could not be confirmed:
      // it is not sent again, but an earlier attempt may have reached its recipients.
      return String.format("The schedule of \"%s\" is cancelled and it is back in your drafts: it will not be sent again. Its earlier "
          + "sending could not be confirmed, so it may already have reached its recipients: check your Sent folder in the Email "
          + "app. draft_id: %s.", StringUtils.defaultString(current.getSubject()), current.getDraftLocalId());
    }
    return String.format("The schedule of \"%s\" is cancelled: it will not be sent, and is back in your drafts. draft_id: %s.",
                         StringUtils.defaultString(current.getSubject()),
                         current.getDraftLocalId());
  }

  // ---------------------------------------------------------------------------
  // Slice 3 - organize (approval-gated)
  // ---------------------------------------------------------------------------

  /**
   * Move one or more emails (by IMAP mailRemoteId) to the Archive folder.
   * <p>
   * Inbox messages only: the ids this toolset hands out are INBOX UIDs, and a UID
   * numbers a message within one folder. Passing the folder explicitly is what keeps
   * that a stated limit rather than a silent assumption (EXO-89367). With a
   * {@code mailbox} (EXO-90555), that shared mailbox's inbox, filed into its own
   * Archive, where the user's rights there allow it.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param mailbox the shared mailbox, blank for the user's own
   * @param emailIds the mails' local ids, all in the inbox of the mailbox named, or null
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail or the mailbox is not found
   * @throws IllegalAccessException if the user may not
   */
  public String archiveEmail(List<Long> mailRemoteIds, String mailbox, List<Long> emailIds) throws ObjectNotFoundException,
                                                                                           IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    List<Long> uids = inboxUidsOf(emailIds, mailRemoteIds, share);
    int failed;
    try {
      failed = emailBoxService.archiveEmail(uids, getCurrentUserName(), inboxOf(share));
    } catch (MailboxRightMissingException | DelegationRevokedException e) {
      throw refusedIn(share, "archive its mail", e);
    }
    int total = uids.size();
    return String.format("Archived %d of %d email(s)%s%s.",
                         total - failed,
                         total,
                         failed > 0 ? " (" + failed + " failed)" : "",
                         inMailboxPhrase(share));
  }

  /**
   * Delete one or more emails (by IMAP mailRemoteId): copies them to Trash then
   * expunges them from the INBOX. Destructive and irreversible. With a {@code mailbox}
   * (EXO-90555), that shared mailbox's inbox, into its own Trash, where the user's
   * rights there allow it.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param mailbox the shared mailbox, blank for the user's own
   * @param emailIds the mails' local ids, all in the inbox of the mailbox named, or null
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail or the mailbox is not found
   * @throws IllegalAccessException if the user may not
   */
  public String deleteEmail(List<Long> mailRemoteIds, String mailbox, List<Long> emailIds) throws ObjectNotFoundException,
                                                                                           IllegalAccessException {
    SharedMailboxEntry share = sharedMailbox(mailbox);
    List<Long> uids = inboxUidsOf(emailIds, mailRemoteIds, share);
    int failed;
    try {
      failed = emailBoxService.deleteEmail(uids, getCurrentUserName(), inboxOf(share));
    } catch (MailboxRightMissingException | DelegationRevokedException e) {
      throw refusedIn(share, "delete its mail", e);
    }
    int total = uids.size();
    return String.format("Deleted %d of %d email(s)%s%s.",
                         total - failed,
                         total,
                         failed > 0 ? " (" + failed + " failed)" : "",
                         inMailboxPhrase(share));
  }

  // ---------------------------------------------------------------------------
  // Slice 4 - categories / labels (remove gated; add ungated, the background
  // auto-categorizer's one tool, which no one can approve)
  // ---------------------------------------------------------------------------

  /**
   * List the categories (labels) currently applied to the user's emails, each with
   * its id and display name. Use it to resolve a category name to the id needed by
   * add_email_category / remove_email_category. Categories not yet used on any email
   * are not listed - create them from the mailbox UI first.
   */
  public List<EmailCategory> listEmailCategories() throws IllegalAccessException {
    return emailBoxService.getEmailCategories(getCurrentUserName(), getCurrentUserLocale());
  }

  /**
   * Tag one or more emails of the user's own INBOX with an existing category id (from
   * list_email_categories). Emails already in the category are skipped. The mails are
   * named by email_ids or by UIDs of the own INBOX ({@link #inboxUidsOf}).
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param categoryId the category
   * @param emailIds the mails' local ids, all in the user's own INBOX, or null
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail is not found
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public String addEmailCategory(List<Long> mailRemoteIds, long categoryId, List<Long> emailIds) throws ObjectNotFoundException,
                                                                                                 IllegalAccessException {
    int linked = emailBoxService.linkEmailsToCategory(inboxUidsOf(emailIds, mailRemoteIds, null), categoryId, getCurrentUserName());
    return String.format("Added category %d to %d email(s).", categoryId, linked);
  }

  /**
   * Remove a category id from one or more emails of the user's own INBOX, named as
   * {@link #addEmailCategory} names them. Emails not currently in the category are
   * skipped.
   *
   * @param mailRemoteIds UIDs of mails of the user's own INBOX, or null
   * @param categoryId the category
   * @param emailIds the mails' local ids, all in the user's own INBOX, or null
   * @return the outcome, in words
   * @throws ObjectNotFoundException when a mail is not found
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  public String removeEmailCategory(List<Long> mailRemoteIds, long categoryId, List<Long> emailIds) throws ObjectNotFoundException,
                                                                                                    IllegalAccessException {
    int unlinked = emailBoxService.unlinkEmailsFromCategory(inboxUidsOf(emailIds, mailRemoteIds, null), categoryId, getCurrentUserName());
    return String.format("Removed category %d from %d email(s).", categoryId, unlinked);
  }

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------

  /**
   * Map an Email domain object to the MCP EmailModel, flattening the HTML body to
   * plain text and surfacing the two ids needed to chain the other tools: the
   * mailRemoteId the write tools key on, and the threadId {@code get_email_thread}
   * takes. The thread id is on the domain object for every cached read, and was simply
   * being dropped here — while the conversation tool's description told callers to
   * expect it (EXO-89372).
   * <p>
   * The folder is given by name, and the UID only for a mail of the user's own INBOX
   * (EXO-90555, {@link #chainableUid}).
   *
   * @param email the cached message
   * @param includeUserEmail whether to carry the user's own address
   * @param share the shared mailbox it was read from, null for the user's own
   * @return the model
   */
  private EmailModel toEmailModel(Email email, boolean includeUserEmail, SharedMailboxEntry share) {
    EmailContent content = email.getContent();
    if (content != null && content.getBody() != null) {
      content.setBody(Jsoup.parse(content.getBody()).text().trim());
    }
    EmailModel model = new EmailModel();
    model.setId(email.getId());
    model.setMailRemoteId(chainableUid(email, share));
    model.setFolder(folderNameOf(email, share));
    model.setThreadId(email.getThreadId());
    model.setUserId(email.getUserId());
    model.setUserEmail(includeUserEmail ? email.getUserEmail() : null);
    model.setSubject(email.getSubject());
    model.setContent(content);
    model.setReceivedDate(email.getReceivedDate());
    model.setSender(email.getSender());
    model.setRead(email.isRead());
    model.setRecent(email.isRecent());
    model.setTo(email.getTo());
    model.setCc(email.getCc());
    model.setBcc(email.getBcc());
    model.setMessageKind(toolValueOf(email.getMessageKind()));
    model.setBouncedRecipients(email.getBouncedRecipients());
    return model;
  }

  /**
   * Map one message of a conversation to what a reader of the whole conversation
   * needs: who wrote it, when, about what, what it said, what came with it — and how
   * to act on it afterwards.
   * <p>
   * That last part is the whole of {@code EXO-89372}. A message read in a conversation
   * used to arrive with no identifier at all, so the one thing a reader most often
   * wants next — reply to THIS message, read the body that was cut, list what was
   * attached — could only be attempted by searching the mailbox again for a subject and
   * a sender and hoping the newest hit was the same message. Both ids the toolset keys
   * on are therefore carried here, and the folder with them: a UID names a message
   * within one folder only, and a conversation reliably spans INBOX and SENT.
   * <p>
   * The folder is passed through exactly as stored rather than defaulted to INBOX when
   * it is missing. Defaulting it would be the same silent assumption EXO-89367 was
   * about; a message that cannot say where it lives should say nothing, and the tool's
   * description tells the caller not to act on the UID of one that does not.
   *
   * <p>
   * In a shared mailbox (EXO-90555) the folder is given by name -- INBOX, SENT or
   * ARCHIVE, through the share's own folder roles -- never as a {@code CUSTOM:<id>} key,
   * so the same rule applies there: a UID is chainable only from a message whose folder
   * is INBOX. A folder of the share with no such role says nothing.
   * <p>
   * Its To and Cc addresses come along (EXO-90592): {@code reply_email} and
   * {@code reply_all} take the recipients the reader read off the message it answers,
   * so that the approval names them.
   *
   * @param email the cached message
   * @param share the shared mailbox read, null for the user's own
   * @return its conversation-reading shape
   */
  private EmailThreadMessageModel toThreadMessageModel(Email email, SharedMailboxEntry share) {
    EmailSender sender = email.getSender();
    return new EmailThreadMessageModel(email.getId(),
                                       chainableUid(email, share),
                                       folderNameOf(email, share),
                                       sender == null ? null : sender.getName(),
                                       sender == null ? null : sender.getAddress(),
                                       addressesOf(email.getTo()),
                                       addressesOf(email.getCc()),
                                       email.getReceivedDate(),
                                       email.getSubject(),
                                       plainTextBody(email),
                                       attachmentNames(email),
                                       toolValueOf(email.getMessageKind()),
                                       email.getBouncedRecipients());
  }

  /**
   * The value a message kind is shown with to the agent (EXO-91995).
   *
   * @param kind the kind, possibly null
   * @return {@code bounce}, {@code auto_reply} or {@code normal}; null when unknown
   */
  private static String toolValueOf(MessageKind kind) {
    return kind == null ? null : kind.toolValue();
  }

  /**
   * The bare addresses of a message's recipients, in their order, blanks left out.
   *
   * @param recipients the recipients, possibly null
   * @return their addresses, never null
   */
  private static List<String> addressesOf(List<EmailRecipient> recipients) {
    if (recipients == null) {
      return List.of();
    }
    return recipients.stream()
                     .filter(Objects::nonNull)
                     .map(EmailRecipient::getAddress)
                     .filter(StringUtils::isNotBlank)
                     .toList();
  }

  /**
   * A message's body as readable text, cut to length.
   * <p>
   * Flattened out of HTML rather than sent as it is stored, for the same reason
   * {@link #toEmailModel} does it: markup is most of a mail body's size and none of
   * its meaning. Cutting comes after flattening, so the limit counts words rather
   * than tags — a 1500-character budget spent on a style attribute would return a
   * message that says nothing.
   *
   * @param email the cached message
   * @return its body as plain text, truncated and marked as such when it was cut
   */
  private String plainTextBody(Email email) {
    EmailContent content = email.getContent();
    if (content == null || content.getBody() == null) {
      return null;
    }
    String text = Jsoup.parse(content.getBody()).text().trim();
    if (text.length() <= THREAD_BODY_MAX_CHARS) {
      return text;
    }
    return text.substring(0, THREAD_BODY_MAX_CHARS) + TRUNCATION_MARKER;
  }

  /**
   * What was attached to a message, by name.
   *
   * @param email the cached message
   * @return the attachment names, empty when there were none
   */
  private List<String> attachmentNames(Email email) {
    EmailContent content = email.getContent();
    if (content == null || content.getAttachments() == null) {
      return List.of();
    }
    return content.getAttachments().stream().map(EmailAttachment::getName).filter(StringUtils::isNotBlank).toList();
  }

  /**
   * Build a truthful mark-read/unread outcome message from the total requested and
   * the number that failed. Never claims success when everything failed: when all
   * emails failed the message is phrased as a clear failure, and when some failed it
   * surfaces the count and the likely cause.
   */
  private String buildReadStatusMessage(int total, int failed, String state) {
    int succeeded = total - failed;
    if (total == 0) {
      return String.format("No email to mark as %s.", state);
    }
    if (failed == 0) {
      return String.format("Marked %d email(s) as %s.", succeeded, state);
    }
    if (failed == total) {
      return String.format("Failed to mark %d email(s) as %s (message not found on server or IMAP write denied).",
                           total,
                           state);
    }
    return String.format("Marked %d of %d email(s) as %s; %d failed (message not found on server or IMAP write denied).",
                         succeeded,
                         total,
                         state,
                         failed);
  }

  /**
   * Build the authenticated download URL for an attachment served by the existing
   * EmailBoxRest endpoint (GET /email-box/attachments/{mailRemoteId}/{attachmentId}),
   * under the add-on's own REST context -- the address the mailbox itself downloads
   * from -- with the folder the UID belongs to when it is not the user's INBOX.
   *
   * @param mailRemoteId the message's UID
   * @param attachmentId the attachment's part id
   * @param folderKey the folder the UID belongs to, null for the user's INBOX
   * @return the URL
   */
  private String buildAttachmentDownloadUrl(long mailRemoteId, String attachmentId, String folderKey) {
    String url = String.format("/email-connector/rest/email-box/attachments/%d/%s", mailRemoteId, attachmentId);
    return folderKey == null ? url : url + "?folder=" + URLEncoder.encode(folderKey, StandardCharsets.UTF_8);
  }

  /**
   * Build an HTML EmailContent body for an outgoing message.
   */
  private EmailContent buildHtmlContent(String bodyHtml) {
    EmailContent content = new EmailContent();
    content.setBody(bodyHtml == null ? "" : bodyHtml);
    content.setHtml(true);
    return content;
  }

  /**
   * Turn a list of raw email addresses into EmailRecipient objects (address only).
   */
  private List<EmailRecipient> toRecipients(List<String> addresses) {
    if (addresses == null) {
      return List.of();
    }
    return addresses.stream()
                    .filter(StringUtils::isNotBlank)
                    .map(address -> new EmailRecipient(null, address.trim(), null, false))
                    .toList();
  }

  /**
   * Build the shared shell of a reply: HTML body, "Re:" subject, and the original
   * Message-ID copied into mailHeaderId so the service sets In-Reply-To/References.
   */
  private Email buildReplyShell(Email original, String bodyHtml) {
    Email reply = new Email();
    reply.setContent(buildHtmlContent(bodyHtml));
    reply.setMailHeaderId(original.getMailHeaderId());
    String subject = original.getSubject() == null ? "" : original.getSubject();
    reply.setSubject(StringUtils.startsWithIgnoreCase(subject, "Re:") ? subject : "Re: " + subject);
    return reply;
  }

  /**
   * Build the HTML body of a forwarded email: the optional new note on top, then a
   * quoted block with the original sender/subject header and the original HTML body.
   */
  private String buildForwardBody(Email original, String bodyHtml) {
    StringBuilder body = new StringBuilder();
    if (StringUtils.isNotBlank(bodyHtml)) {
      body.append(bodyHtml);
    }
    body.append("<br/><hr/><div>---------- Forwarded message ----------</div>");
    if (original.getSender() != null) {
      body.append("<div>From: ")
          .append(StringUtils.defaultString(original.getSender().getName()))
          .append(" &lt;")
          .append(StringUtils.defaultString(original.getSender().getAddress()))
          .append("&gt;</div>");
    }
    body.append("<div>Subject: ").append(StringUtils.defaultString(original.getSubject())).append("</div><br/>");
    if (original.getContent() != null && original.getContent().getBody() != null) {
      body.append(original.getContent().getBody());
    }
    return body.toString();
  }

  /**
   * Wrap the original sender as the single recipient of a reply.
   */
  private List<EmailRecipient> senderAsRecipients(Email original) {
    String address = senderAddress(original);
    if (StringUtils.isBlank(address)) {
      throw new IllegalStateException("Original email has no sender address to reply to");
    }
    EmailSender sender = original.getSender();
    return List.of(new EmailRecipient(sender != null ? sender.getName() : null, address, null, false));
  }

  /**
   * Extract the sender email address from the original email.
   */
  private String senderAddress(Email original) {
    return original.getSender() != null ? original.getSender().getAddress() : null;
  }

  /**
   * Refuse a reply whose recipients, as the agent passed them, are not the ones worked
   * out from the original (EXO-90592). The approval card is drawn from the tool's
   * arguments before the tool runs, so this check is what makes the card true: the
   * user approved these addresses, and the reply goes to exactly them or not at all.
   * <p>
   * Each given entry must be a bare address ({@link #requireBareAddresses}): the card
   * shows the entry as it was given, through a sanitised HTML rendering, so a display
   * name would be shown where the address it wraps is swallowed as a tag -- the card
   * would name one person while the reply goes to another. The two lists are then
   * compared as sets of {@link #normalisedAddress normalised} addresses: order,
   * repetition, the case of ASCII letters and surrounding blanks do not count, an
   * address does. The
   * {@code tolerated} addresses -- the ones the server's own rule leaves out -- are
   * dropped from the given list before comparing. Whatever is given, the caller sends
   * the list worked out, never the one given.
   *
   * @param field the argument's name, for the refusal
   * @param given the addresses the agent passed, possibly null
   * @param derived the recipients worked out from the original
   * @param tolerated normalised addresses the given list may carry although the
   *          derived one leaves them out
   * @throws IllegalArgumentException when an entry is not a bare address, or the two
   *           differ; nothing has been sent
   */
  private static void requireSameRecipients(String field,
                                            List<String> given,
                                            List<EmailRecipient> derived,
                                            Set<String> tolerated) {
    requireBareAddresses(field, given);
    requireShowableDerived(field, derived);
    Set<String> expected = derived == null ? Set.of()
                                           : derived.stream()
                                                    .filter(Objects::nonNull)
                                                    .map(recipient -> normalisedAddress(recipient.getAddress()))
                                                    .filter(StringUtils::isNotEmpty)
                                                    .collect(Collectors.toCollection(LinkedHashSet::new));
    Set<String> actual = given == null ? Set.of()
                                       : given.stream()
                                              .map(EmailMcpTool::normalisedAddress)
                                              .filter(address -> !tolerated.contains(address))
                                              .collect(Collectors.toCollection(LinkedHashSet::new));
    if (!expected.equals(actual)) {
      throw new IllegalArgumentException(String.format("Nothing was sent: %s must name exactly the addresses the reply goes to, "
          + "worked out from the email: [%s]; it named [%s]. Read them off the email, never add or change one, and ask the "
          + "user to approve again with those addresses shown.",
                                                       field,
                                                       String.join(", ", expected),
                                                       given == null ? "" : String.join(", ", given)));
    }
  }

  /**
   * Refuse any given recipient that is not a bare address once trimmed
   * ({@link #isBareAddress}): a blank entry, or one carrying a blank, an angle bracket,
   * a quote, a comma, a semicolon or an ampersand -- a display name, an empty
   * {@code <>}, two addresses in one, a character entity. The approval card renders
   * the entry as given, as sanitised HTML, so what it shows must be the address itself
   * and nothing an HTML parser could swallow (EXO-90592).
   *
   * @param field the argument's name, for the refusal
   * @param given the addresses the agent passed, possibly null
   * @throws IllegalArgumentException naming the first entry that is not a bare
   *           address; nothing has been sent
   */
  private static void requireBareAddresses(String field, List<String> given) {
    requireBareAddresses(field, given, "sent");
  }

  /**
   * {@link #requireBareAddresses(String, List)}, naming in the refusal what was not done
   * (EXO-91996): a refused reschedule or cancel sent nothing either way, and says what
   * it did not do.
   *
   * @param field the argument's name, for the refusal
   * @param given the addresses the agent passed, possibly null
   * @param what what was not done: sent, scheduled, rescheduled or cancelled
   * @throws IllegalArgumentException naming the first entry that is not a bare
   *           address; nothing has been done
   */
  private static void requireBareAddresses(String field, List<String> given, String what) {
    if (given == null) {
      return;
    }
    for (String entry : given) {
      if (!isBareAddress(entry)) {
        throw new IllegalArgumentException(String.format("Nothing was %s: %s must list bare addresses, such as alice@acme.com -- "
            + "no name, no brackets, no blank entry; \"%s\" is not one. Call again with the bare addresses read off the email, "
            + "and ask the user to approve again.", what, field, StringUtils.defaultString(entry)));
      }
    }
  }

  /**
   * Refuse a reply one of whose recipients, as worked out from the original, is not a
   * bare address -- a group such as {@code undisclosed-recipients:;}, a quoted local
   * part with a blank. No given list could match it, since every given entry must be
   * bare ({@link #requireBareAddresses}), and the card could not show it truthfully
   * either; so the refusal says so, rather than asking the agent for an address it
   * cannot give.
   *
   * @param field the argument's name, for the refusal
   * @param derived the recipients worked out from the original, possibly null
   * @throws IllegalArgumentException naming the first such recipient; nothing has been
   *           sent
   */
  private static void requireShowableDerived(String field, List<EmailRecipient> derived) {
    if (derived == null) {
      return;
    }
    for (EmailRecipient recipient : derived) {
      if (recipient != null && StringUtils.isNotBlank(recipient.getAddress()) && !isBareAddress(recipient.getAddress())) {
        String instead = "to".equals(field) ? "forward the email, or write a new one, to the addresses the user names"
                                            : "to answer the sender alone use reply_email, or forward the email to the addresses "
                                                + "the user names";
        throw new IllegalArgumentException(String.format("Nothing was sent: the email lists, in what would be the reply's %s, "
            + "\"%s\", which is not an address a reply can be approved for. Tell the user; %s.",
                                                         field,
                                                         recipient.getAddress(),
                                                         instead));
      }
    }
  }

  /**
   * Whether an entry, trimmed, is a bare address as the approval card can show it: not
   * blank, and carrying no blank, angle bracket, quote, comma, semicolon nor ampersand
   * -- the last because the card's sanitised HTML decodes a character entity, so an
   * entry could show another address than it spells.
   *
   * @param entry the entry, possibly null
   * @return true for a bare address
   */
  private static boolean isBareAddress(String entry) {
    return EmailAddressRules.isBareAddress(entry);
  }

  /**
   * An address as recipients are compared: trimmed, its ASCII letters lower-cased
   * ({@link EmailAddressRules#normalisedAddress}). Nothing else is taken away -- a
   * given entry is a bare address ({@link #requireBareAddresses}), so what is
   * compared is what the approval card shows.
   *
   * @param address the address, possibly null
   * @return the address, trimmed, its ASCII letters lower-cased; empty for a blank one
   */
  private static String normalisedAddress(String address) {
    return EmailAddressRules.normalisedAddress(address);
  }

  /**
   * The addresses a reply-all's Cc leaves out, normalised: the user's own and, from a
   * shared mailbox, its owner's.
   *
   * @param selfAddress the user's own address, possibly null
   * @param share the shared mailbox, null for the user's own
   * @return the normalised addresses left out of the Cc
   */
  private static Set<String> leftOutOfCc(String selfAddress, SharedMailboxEntry share) {
    Set<String> leftOut = new HashSet<>();
    leftOut.add(normalisedAddress(selfAddress));
    if (share != null) {
      leftOut.add(normalisedAddress(share.ownerMailbox()));
    }
    leftOut.remove("");
    return leftOut;
  }

  /**
   * Whether two addresses are the same as recipients are compared
   * ({@link #normalisedAddress}).
   *
   * @param address an address, possibly null
   * @param other another address, possibly null
   * @return true when both are given and the same once normalised
   */
  private static boolean sameAddress(String address, String other) {
    return StringUtils.isNotBlank(address) && StringUtils.isNotBlank(other) && normalisedAddress(address).equals(normalisedAddress(other));
  }

  /**
   * Append recipients to the target list, skipping blanks and the excluded (self)
   * address so the current user is never CC'd back on their own reply-all.
   */
  private void addRecipientsExcluding(List<EmailRecipient> target, List<EmailRecipient> source, String excludedAddress) {
    if (source == null) {
      return;
    }
    source.stream()
          .filter(Objects::nonNull)
          .filter(recipient -> StringUtils.isNotBlank(recipient.getAddress()))
          .filter(recipient -> !sameAddress(recipient.getAddress(), excludedAddress))
          .forEach(target::add);
  }

  // ---------------------------------------------------------------------------
  // Draft helpers (EXO-91674)
  // ---------------------------------------------------------------------------

  /**
   * A draft of the user's own mailbox that the draft tools may act on: found under the
   * id, not scheduled, and not written in a mailbox shared with the user.
   *
   * @param draftId the draft's id
   * @param username the user
   * @param what what the caller is about to do with it, for a refusal: changed, sent or
   *          deleted
   * @return the stored draft
   * @throws ObjectNotFoundException when the user has no such draft
   * @throws IllegalAccessException if the user has no usable mailbox
   * @throws IllegalArgumentException when the draft is scheduled or belongs to a shared
   *           mailbox
   */
  private Email ownDraft(String draftId, String username, String what) throws ObjectNotFoundException, IllegalAccessException {
    if (StringUtils.isBlank(draftId)) {
      throw new IllegalArgumentException("draft_id is required: pass the draft_id create_email_draft or list_email_drafts gave.");
    }
    Email stored = emailBoxService.getDraft(draftId.trim(), username);
    if (stored == null) {
      throw new ObjectNotFoundException(draftNotFound(draftId));
    }
    requireActionable(stored, draftId, what);
    return stored;
  }

  /**
   * Refuse a draft the draft tools do not act on: one scheduled to be sent, or one
   * written in a mailbox shared with the user. Applied on the read, and again on the row
   * under the draft's lock by the writes that cannot be undone.
   *
   * @param draft the stored draft, marked scheduled when it is
   * @param draftId the draft's id, for the message
   * @param what what the caller is about to do with it: changed, sent or deleted
   * @throws IllegalArgumentException when the draft is one of those; nothing was done
   */
  private static void requireActionable(Email draft, String draftId, String what) {
    if (draft.getSendDelegationId() != null) {
      throw new IllegalArgumentException(String.format("Draft %s was written in a mailbox shared with you, so it cannot be %s here: "
          + "the user opens it in the Email app. Nothing was done.", draftId, what));
    }
    if (draft.isScheduled()) {
      throw scheduledDraftRefusal(draftId, what);
    }
  }

  /**
   * Refuse the recipients of a deletion that are not bare addresses, as the card shows
   * them.
   *
   * @param to the recipients the call gives, possibly null
   * @throws IllegalArgumentException when one is not; nothing was deleted
   */
  private static void requireBareRecipients(List<String> to) {
    if (to != null && to.stream().anyMatch(entry -> !isBareAddress(entry))) {
      throw new IllegalArgumentException("Nothing was deleted: to must list bare addresses, such as alice@acme.com, as "
          + "list_email_drafts reads them. Ask the user to approve again with those addresses shown.");
    }
  }

  /**
   * Refuse, as the deletion does, a draft it would not delete: before its user is asked
   * to approve it (EXO-98516).
   *
   * @param draft the stored draft
   * @param draftId the draft's id, for the message
   * @param subject the subject the call gives
   * @param to the recipients the call gives
   * @throws IllegalArgumentException when the deletion would refuse it
   */
  static void requireDeletable(Email draft, String draftId, String subject, List<String> to) {
    requireBareRecipients(to);
    requireActionable(draft, draftId, DELETED);
    requireSameDraft(draft, subject, to);
  }

  /**
   * Refuse to delete a draft whose subject or recipients are not the ones the user
   * approved.
   *
   * @param draft the stored draft
   * @param subject the subject the user approved
   * @param to the recipients the user approved
   * @throws IllegalArgumentException when they differ; nothing was deleted
   */
  private static void requireSameDraft(Email draft, String subject, List<String> to) {
    if (!StringUtils.equals(StringUtils.trimToEmpty(subject), StringUtils.trimToEmpty(draft.getSubject()))
        || !sameAddresses(to, draft.getTo())) {
      throw new IllegalArgumentException(String.format("Nothing was deleted: subject and to must be the draft's own, \"%s\" to [%s]. "
          + "Read it with list_email_drafts and ask the user to approve again.",
                                                       StringUtils.defaultString(draft.getSubject()),
                                                       String.join(", ", addressesOf(draft.getTo()))));
    }
  }

  /**
   * The refusal of a draft id that names no draft of the user.
   *
   * @param draftId the id given
   * @return the message
   */
  private static String draftNotFound(String draftId) {
    return String.format("No draft with draft_id %s in your mailbox: it was sent, deleted, or never existed. "
        + "list_email_drafts lists the drafts there are.", draftId);
  }

  /**
   * The refusal of a write on a scheduled draft, which the Email app keeps frozen until
   * its schedule is cancelled.
   *
   * @param draftId the draft's id
   * @param what what was refused: changed, sent, deleted or scheduled
   * @return the exception to throw
   */
  private static IllegalArgumentException scheduledDraftRefusal(String draftId, String what) {
    return new IllegalArgumentException(String.format("Draft %s is scheduled to be sent, so it cannot be %s here: list_scheduled_emails "
        + "shows it, reschedule_email changes its time and cancel_scheduled_email puts it back in the drafts. Nothing was done.",
                                                      draftId,
                                                      what));
  }

  /**
   * A refusal of the scheduled-send service, in words: a message code it answers with
   * is replaced by what the model can do about it, and anything else -- the draft
   * checks' own refusals, already in words -- is kept.
   *
   * @param e the refusal
   * @param draftId the draft's id
   * @param what what was refused: scheduled or rescheduled
   * @return the exception to throw
   */
  private static IllegalArgumentException scheduleRefusal(IllegalArgumentException e, String draftId, String what) {
    String code = e.getMessage();
    String message = code == null ? null : SCHEDULE_MESSAGES.get(code);
    if (message != null) {
      return new IllegalArgumentException(String.format("%s Nothing was %s.", message, what), e);
    }
    if (code != null && code.startsWith("emailConnector.")) {
      return new IllegalArgumentException(String.format("Draft %s cannot be %s here (%s): the user schedules it from the Email app. "
          + "Nothing was %s.", draftId, what, code, what), e);
    }
    return e;
  }

  /**
   * The refusal of a scheduled mail whose state forbids the change: being sent, sent, or
   * sent without confirmation.
   *
   * @param e the service's refusal
   * @param draftId the mail's draft_id
   * @param what what was refused: rescheduled or cancelled
   * @return the exception to throw
   */
  private static IllegalArgumentException scheduledStateRefusal(ScheduledSendConflictException e, String draftId, String what) {
    if (EmailScheduledSendService.UNCERTAIN_CONFLICT.equals(e.getMessage())) {
      return new IllegalArgumentException(String.format("The scheduled mail %s may already have been sent: its sending could not be "
          + "confirmed, so it cannot be %s here. The user checks their Sent folder and decides in the Email app. Nothing was done.",
                                                        draftId,
                                                        what),
                                          e);
    }
    return new IllegalArgumentException(String.format("The scheduled mail %s is being sent or was sent, so it cannot be %s. "
        + "Nothing was done.", draftId, what), e);
  }

  /**
   * The refusal of a change that waited too long on the scheduled mail: an edit of it in
   * the Email app held it past the database's lock-wait limit, where the engine has one
   * (MySQL's innodb_lock_wait_timeout, 50 s by default; PostgreSQL's lock_timeout is
   * none by default, and the change then waits for the edit to commit).
   *
   * @param e the database's refusal
   * @param draftId the mail's draft_id
   * @param what what was refused: rescheduled or cancelled
   * @return the exception to throw
   */
  private static IllegalArgumentException beingEditedRefusal(PessimisticLockingFailureException e, String draftId, String what) {
    LOG.debug("The scheduled mail {} was held by another change", draftId, e);
    return new IllegalArgumentException(String.format("The scheduled mail %s is being changed in the Email app, so it was not %s. "
        + "Try again in a moment. Nothing was done.", draftId, what));
  }

  /**
   * One of the user's scheduled mails, by its draft_id.
   *
   * @param draftId the draft_id given
   * @param username the user
   * @return the scheduled mail
   * @throws ObjectNotFoundException when the user has no such scheduled mail
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private ScheduledEmail scheduledEmail(String draftId, String username) throws ObjectNotFoundException, IllegalAccessException {
    if (StringUtils.isBlank(draftId)) {
      throw new IllegalArgumentException("draft_id is required: pass the draft_id list_scheduled_emails gave.");
    }
    ScheduledEmail scheduled;
    try {
      scheduled = emailScheduledSendService.getScheduledEmail(draftId.trim(), username);
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(scheduledNotFound(draftId));
    }
    // What the Scheduled view does not list is not the scheduled-send tools' to act on: a
    // mail sent, or one held for its Undo wait, which the Email app offers no action on.
    if (scheduled.getStatus() == ScheduledSendStatus.HELD) {
      throw new IllegalArgumentException(String.format("The mail %s is about to be sent, waiting out the user's Undo delay: only the "
          + "user takes it back, with Undo in the Email app. Nothing was done.", draftId));
    }
    if (scheduled.getStatus() == ScheduledSendStatus.SENT) {
      throw new ObjectNotFoundException(scheduledNotFound(draftId));
    }
    return scheduled;
  }

  /**
   * The refusal of a draft_id that names no scheduled mail of the user.
   *
   * @param draftId the id given
   * @return the message
   */
  private static String scheduledNotFound(String draftId) {
    return String.format("No scheduled mail with draft_id %s: it was sent, cancelled, or never scheduled. "
        + "list_scheduled_emails lists the scheduled mails there are.", draftId);
  }

  /**
   * Refuse to change a scheduled mail whose subject or recipients are not the ones the
   * user approved.
   *
   * @param scheduled the scheduled mail as stored
   * @param subject the subject the user approved
   * @param to the recipients the user approved
   * @param what what was refused: rescheduled or cancelled
   * @throws IllegalArgumentException when they differ; nothing was done
   */
  private static void requireSameScheduledEmail(ScheduledEmail scheduled, String subject, List<String> to, String what) {
    requireBareAddresses("to", to, what);
    if (!StringUtils.equals(StringUtils.trimToEmpty(subject), StringUtils.trimToEmpty(scheduled.getSubject()))
        || !sameAddresses(to, scheduled.getTo())) {
      throw new IllegalArgumentException(String.format("Nothing was %s: subject and to must be the scheduled mail's own, \"%s\" to [%s]. "
          + "Read it with list_scheduled_emails and ask the user to approve again.",
                                                       what,
                                                       StringUtils.defaultString(scheduled.getSubject()),
                                                       String.join(", ", addressesOf(scheduled.getTo()))));
    }
  }

  /**
   * The time zone a time to send at is read in: the one the call names, else the user's
   * own as the platform records it, else the fallback.
   *
   * @param timeZone the zone the call names, possibly blank
   * @param username the user
   * @param fallback the zone to use when neither is known, possibly null
   * @param what what is refused when no zone is known: scheduled or rescheduled
   * @return the zone
   * @throws IllegalArgumentException when no zone is known or the one named is not a zone
   */
  private ZoneId zoneOf(String timeZone, String username, String fallback, String what) {
    String candidate = StringUtils.trimToNull(timeZone);
    if (candidate == null) {
      candidate = StringUtils.trimToNull(userTimeZoneService.getUserTimeZone(username));
    }
    if (candidate == null) {
      candidate = StringUtils.trimToNull(fallback);
    }
    if (candidate == null) {
      throw new IllegalArgumentException(String.format("The user's time zone is not known: ask the user which time zone send_at is in, "
          + "and pass it as time_zone, such as Europe/Paris. Nothing was %s.", what));
    }
    try {
      return ZoneId.of(candidate);
    } catch (DateTimeException e) {
      throw new IllegalArgumentException(String.format("\"%s\" is not a time zone: pass an IANA name, such as Europe/Paris. "
          + "Nothing was %s.", candidate, what), e);
    }
  }

  /**
   * The instant a local date and time names in a zone. A time the zone skips (clocks
   * moved forward) or shows twice (clocks moved back) is refused rather than moved, since
   * the user approved the time as written.
   *
   * @param sendAt the local time, such as 2026-10-23T08:30
   * @param zone the zone it is read in
   * @param what what is refused when it cannot be read: scheduled or rescheduled
   * @return the instant, epoch milliseconds
   * @throws IllegalArgumentException when it is blank, cannot be read, is not one
   *           instant in the zone, or is out of any reach
   */
  private static long instantOf(String sendAt, ZoneId zone, String what) {
    LocalDateTime local;
    try {
      local = LocalDateTime.parse(StringUtils.trimToEmpty(sendAt));
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(String.format("send_at must be a local date and time, such as 2026-10-23T08:30, with no "
          + "offset: it is read in time_zone. Nothing was %s.", what), e);
    }
    List<ZoneOffset> offsets = zone.getRules().getValidOffsets(local);
    if (offsets.size() != 1) {
      throw new IllegalArgumentException(String.format("%s does not name one moment in %s: the clocks change then (%s). Ask the user "
          + "for another time. Nothing was %s.",
                                                       sendAt.trim(),
                                                       zone.getId(),
                                                       offsets.isEmpty() ? "that hour is skipped" : "that hour comes twice",
                                                       what));
    }
    try {
      return local.toInstant(offsets.get(0)).toEpochMilli();
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException(String.format("%s Nothing was %s.",
                                                       SCHEDULE_MESSAGES.get(EmailScheduledSendService.DATE_TOO_FAR),
                                                       what),
                                         e);
    }
  }

  /**
   * A scheduled mail as the scheduled-send tools return it.
   *
   * @param scheduled the scheduled mail
   * @return the model
   */
  private ScheduledEmailModel toScheduledModel(ScheduledEmail scheduled) {
    ZoneId zone;
    try {
      zone = ZoneId.of(scheduled.getTimeZone());
    } catch (RuntimeException e) {
      zone = ZoneOffset.UTC;
    }
    Instant instant = Instant.ofEpochMilli(scheduled.getScheduledDate()).truncatedTo(ChronoUnit.SECONDS);
    return new ScheduledEmailModel(scheduled.getDraftLocalId(),
                                   addressesOf(scheduled.getTo()),
                                   scheduled.getSubject(),
                                   scheduled.getSnippet(),
                                   instant.atZone(zone).toLocalDateTime().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                                   zone.getId(),
                                   instant.toString(),
                                   scheduled.getStatus() == null ? null : scheduled.getStatus().name(),
                                   scheduled.getLastError(),
                                   scheduled.getMailbox() == null ? null : scheduled.getMailbox().ownerMailbox(),
                                   scheduledLink());
  }

  /**
   * Refuse recipients a draft cannot carry: an entry that is not a bare address.
   *
   * @param to the recipients, possibly null
   * @param cc the copied recipients, possibly null
   * @param bcc the blind-copied recipients, possibly null
   * @throws IllegalArgumentException naming the first entry that is not a bare address
   */
  private static void requireDraftAddresses(List<String> to, List<String> cc, List<String> bcc) {
    for (List<String> addresses : Arrays.asList(to, cc, bcc)) {
      if (addresses == null) {
        continue;
      }
      for (String entry : addresses) {
        if (StringUtils.isNotBlank(entry) && !isBareAddress(entry)) {
          throw new IllegalArgumentException(String.format("\"%s\" is not a bare address, such as alice@acme.com -- no name, "
              + "no brackets. Nothing was saved.", entry));
        }
      }
    }
  }

  /**
   * Refuse to act on a draft that no longer says what the user approved: the approval
   * card shows the arguments, so the recipients and the subject must be the draft's own.
   *
   * @param stored the draft as stored
   * @param to the recipients the user approved
   * @param cc the copied recipients the user approved
   * @param bcc the blind-copied recipients the user approved
   * @param subject the subject the user approved
   * @param what what was refused, for the message
   * @throws IllegalArgumentException when they differ; nothing was done
   */
  private static void requireDraftSays(Email stored,
                                       List<String> to,
                                       List<String> cc,
                                       List<String> bcc,
                                       String subject,
                                       String what) {
    requireBareAddresses("to", to, what);
    requireBareAddresses("cc", cc, what);
    requireBareAddresses("bcc", bcc, what);
    if (!sameAddresses(to, stored.getTo()) || !sameAddresses(cc, stored.getCc()) || !sameAddresses(bcc, stored.getBcc())
        || !StringUtils.equals(StringUtils.trimToEmpty(subject), StringUtils.trimToEmpty(stored.getSubject()))) {
      throw new IllegalArgumentException(String.format("Nothing was %s: the draft now says to [%s], cc [%s], bcc [%s], subject \"%s\". "
          + "Pass exactly those, and ask the user to approve again with them shown.",
                                                       what,
                                                       String.join(", ", addressesOf(stored.getTo())),
                                                       String.join(", ", addressesOf(stored.getCc())),
                                                       String.join(", ", addressesOf(stored.getBcc())),
                                                       StringUtils.defaultString(stored.getSubject())));
    }
  }

  /**
   * Refuse a send whose arguments do not name the files the draft carries, so the
   * approval card shows every file that leaves: the names, each as many times as the
   * draft carries it, in any order.
   *
   * @param stored the draft as stored
   * @param attachments the file names given, possibly null for none
   * @throws IllegalArgumentException naming the draft's files when they differ
   */
  private void requireDraftFiles(Email stored, List<String> attachments) {
    List<String> carried = attachmentNames(stored).stream().map(String::trim).sorted().toList();
    List<String> given = attachments == null ? List.of()
                                             : attachments.stream()
                                                          .filter(StringUtils::isNotBlank)
                                                          .map(String::trim)
                                                          .sorted()
                                                          .toList();
    if (!carried.equals(given)) {
      throw new IllegalArgumentException(String.format("Nothing was sent: the draft now carries the files [%s]. Pass exactly those "
          + "in attachments, and ask the user to approve again with them shown.", String.join(", ", attachmentNames(stored))));
    }
  }

  /**
   * Whether the addresses given are the recipients' addresses, as sets of normalised
   * addresses: order, repetition and case do not count.
   *
   * @param given the addresses given, possibly null
   * @param recipients the recipients, possibly null
   * @return true when they name the same addresses
   */
  private static boolean sameAddresses(List<String> given, List<EmailRecipient> recipients) {
    Set<String> expected = addressesOf(recipients).stream()
                                                  .map(EmailMcpTool::normalisedAddress)
                                                  .filter(StringUtils::isNotEmpty)
                                                  .collect(Collectors.toSet());
    Set<String> actual = given == null ? Set.of()
                                       : given.stream()
                                              .map(EmailMcpTool::normalisedAddress)
                                              .filter(StringUtils::isNotEmpty)
                                              .collect(Collectors.toSet());
    return expected.equals(actual);
  }

  /**
   * Whether a list of addresses names none.
   *
   * @param addresses the addresses, possibly null
   * @return true when no entry is a non-blank address
   */
  private static boolean isEmpty(List<String> addresses) {
    return addresses == null || addresses.stream().noneMatch(StringUtils::isNotBlank);
  }

  /**
   * Every address of a draft, in to, cc and bcc, lower-cased: what a recipient filter
   * matches.
   *
   * @param draft the draft
   * @return the addresses
   */
  private static List<String> draftAddresses(Email draft) {
    List<String> addresses = new ArrayList<>();
    addresses.addAll(addressesOf(draft.getTo()));
    addresses.addAll(addressesOf(draft.getCc()));
    addresses.addAll(addressesOf(draft.getBcc()));
    return addresses.stream().map(StringUtils::lowerCase).toList();
  }

  /**
   * When a draft was last changed.
   *
   * @param draft the draft
   * @return its last change, or its date when it carries none
   */
  private static Date lastModified(Email draft) {
    return draft.getDraftUpdatedDate() != null ? draft.getDraftUpdatedDate() : draft.getReceivedDate();
  }

  /**
   * A body with the user's signature under it, built as the composer builds it: the
   * user's own signature or, failing that, the default one, in its signature block. The
   * body alone when the user turned their signature off or has none.
   *
   * @param body the HTML body
   * @param username the user
   * @return the body to store
   */
  private String withSignature(String body, String username) {
    String block = signatureBlock(username);
    if (block == null) {
      return body;
    }
    return StringUtils.isBlank(body) ? "<br><br>" + block : body + "<br><br>" + block;
  }

  /**
   * The user's signature block as the composer writes it, or null when they turned their
   * signature off or have none. The platform's own markup, trusted as it is.
   *
   * @param username the user
   * @return the block, or null
   */
  private String signatureBlock(String username) {
    EmailSignature signature = emailSignatureService.getEmailSignature(username);
    if (signature == null || Boolean.FALSE.equals(signature.getEnabled())) {
      return null;
    }
    String html = StringUtils.firstNonBlank(signature.getCustomHtml(), signature.getDefaultHtml());
    return StringUtils.isBlank(html) ? null : "<div class=\"ec-signature\">" + html + "</div>";
  }

  /**
   * A whole draft body given back to update_email_draft, cleaned. What the platform itself
   * put in the draft is set aside and kept: the user's current signature block, when the
   * body holds it as create_email_draft wrote it -- whatever images the user's own
   * signature shows -- and, anywhere else, the signature logo, recognised by its address
   * however the composer wrote the markup and whichever version it shows, put back as a
   * minimal image of that address. The rest is cleaned like a new body. Any other image
   * makes the body refused rather than stored poorer than the user left it: the user
   * changes it in the Email app.
   *
   * @param html the body given
   * @param username the user, whose signature block is kept
   * @return the body to store
   * @throws IllegalArgumentException when the body shows another image, or loads remote
   *           content; nothing is saved
   */
  private String cleanDraftBody(String html, String username) {
    String block = signatureBlock(username);
    if (block == null) {
      return cleanDraftBody(html);
    }
    // Found in the parsed document, never in the raw text: a copy of the block inside an
    // attribute value is text of that attribute, not an element, and is cleaned with it.
    // The block is replaced by a text node, which the cleaning keeps as text, so it is put
    // back where an element can stand and nowhere else.
    Document document = Jsoup.parse(html);
    document.outputSettings().prettyPrint(false);
    String expected = signatureElementHtml(block);
    Element found = null;
    for (Element candidate : document.select("div.ec-signature")) {
      if (expected.equals(candidate.outerHtml())) {
        found = candidate;
      }
    }
    if (found == null) {
      return cleanDraftBody(html);
    }
    String marker = "ecsignatureblock" + UUID.randomUUID().toString().replace("-", "");
    found.replaceWith(new TextNode(marker));
    return cleanDraftBody(document.outerHtml()).replace(marker, block);
  }

  /**
   * The signature block as an element of a parsed body serialises, to recognise it in a
   * body given back whatever the quoting of its attributes.
   *
   * @param block the block's markup
   * @return the block's element, serialised
   */
  private static String signatureElementHtml(String block) {
    Document parsed = Jsoup.parseBodyFragment(block);
    parsed.outputSettings().prettyPrint(false);
    Element element = parsed.body().children().first();
    return element == null ? block : element.outerHtml();
  }

  /**
   * A whole draft body given back to update_email_draft, cleaned, the signature logo set
   * aside by its address as {@link #cleanDraftBody(String, String)} says.
   *
   * @param html the body given
   * @return the body to store
   * @throws IllegalArgumentException when the body shows another image, or loads remote
   *           content; nothing is saved
   */
  private static String cleanDraftBody(String html) {
    // The whole document, as showsImages and the cleaning parse it, so that what they
    // read once the logos are set aside still holds a body tag's style and background.
    Document document = Jsoup.parse(html);
    document.outputSettings().prettyPrint(false);
    String marker = "ecsignaturelogo" + UUID.randomUUID().toString().replace("-", "");
    List<String> logos = new ArrayList<>();
    for (Element image : document.select("img")) {
      if (SIGNATURE_LOGO_SOURCE.matcher(StringUtils.defaultString(image.attr("src"))).matches()) {
        image.replaceWith(new TextNode(marker + logos.size() + marker));
        logos.add(signatureLogo(image));
      }
    }
    String cleaned = cleanUpdatedHtml(logos.isEmpty() ? html : document.outerHtml());
    for (int i = 0; i < logos.size(); i++) {
      cleaned = cleaned.replace(marker + i + marker, logos.get(i));
    }
    return cleaned;
  }

  /**
   * The user's signature logo rebuilt from the image found in a body: its address, which
   * matched {@link #SIGNATURE_LOGO_SOURCE}, its alternative text, and the height the
   * signature gives it -- nothing else of what the body carried.
   *
   * @param image the image found
   * @return the markup to put back
   */
  private static String signatureLogo(Element image) {
    Element logo = new Element("img").attr("src", image.attr("src")).attr("alt", image.attr("alt"));
    if (image.attr(HEIGHT).matches("\\d{1,4}")) {
      logo.attr(HEIGHT, image.attr(HEIGHT));
    }
    logo.attr(STYLE, "max-height:48px;");
    return logo.outerHtml();
  }

  /**
   * Part of a body given back to update_email_draft, cleaned, refused when it shows an
   * image: the cleaning could take one of the user's away -- a pasted image, an older
   * signature's logo, a quoted mail's picture -- and telling which it keeps means reading
   * CSS as it does. A body with images is the user's to change, in the Email app; a body
   * of text, formatting and links loses nothing to the cleaning.
   *
   * @param html the HTML
   * @return the cleaned HTML
   * @throws IllegalArgumentException when the HTML shows an image, or loads remote
   *           content; nothing is saved
   */
  private static String cleanUpdatedHtml(String html) {
    if (showsImages(html)) {
      throw new IllegalArgumentException("body_html shows images (pasted images, a quoted mail's pictures, a signature's "
          + "pictures once the signature changed or the Email app saved the draft), which "
          + "changing it here could drop. Change the subject or the recipients only, and ask the user to change the body in "
          + "the Email app. Nothing was saved.");
    }
    return cleanDraftHtml(html);
  }

  /**
   * Whether HTML shows an image, or may: an image element, a {@code background}
   * attribute, or CSS -- a style attribute or a style sheet -- calling any function that
   * takes an image, or holding an escape or a comment that could hide one.
   *
   * @param html the HTML, possibly blank
   * @return true when it does or may
   */
  private static boolean showsImages(String html) {
    if (StringUtils.isBlank(html)) {
      return false;
    }
    // A whole document, as the cleaning parses it: a body tag's own style and background
    // are read too, which a fragment parse drops.
    Document document = Jsoup.parse(html);
    if (!document.select("img, [background]").isEmpty()) {
      return true;
    }
    List<String> styles = new ArrayList<>();
    document.select("[style]").forEach(element -> styles.add(element.attr(STYLE)));
    document.select(STYLE).forEach(element -> styles.add(element.data()));
    return styles.stream().anyMatch(style -> CSS_IMAGE_CALL.matcher(style).find() || style.contains("\\") || style.contains("/*"));
  }

  /**
   * HTML the model wrote, cleaned as a received mail is cleaned for the reader with remote
   * content blocked: a draft is shown to its owner, and pushed to their mail server's
   * Drafts folder, without that cleaning, so whatever it would fetch -- an image or a
   * stylesheet address carrying mailbox content -- would leave the user's browser when
   * they open it to review it.
   * <p>
   * The refusal of remote content is a backstop: every caller refuses a body that shows
   * an image first ({@link #showsImages}), which covers each case the cleaning reports as
   * remote today. It stays so that a body reaching the cleaning by another path, or a
   * cleaning that reports more, still saves nothing that would fetch.
   *
   * @param html the HTML, possibly null
   * @return the cleaned HTML, empty for a blank one
   * @throws IllegalArgumentException when the HTML loads remote content; nothing is saved
   */
  static String cleanDraftHtml(String html) {
    SanitizedEmailBody clean = EmailHtmlSanitizer.sanitize(html, false);
    if (clean.remoteContentBlocked()) {
      throw new IllegalArgumentException("body_html loads images or styles from the internet, which a draft written here cannot "
          + "carry. Write text, formatting and links only; when they come from the user's own content, such as a quoted mail, "
          + "leave the body to the user in the Email app. Nothing was saved.");
    }
    return clean.html();
  }

  /**
   * The refusal of a change to a draft saved since it was read.
   *
   * @param draftId the draft's id
   * @return the exception to throw
   */
  private static IllegalArgumentException changedMeanwhile(String draftId) {
    return new IllegalArgumentException(String.format("Draft %s was changed, in the Email app or elsewhere, since you read it: nothing "
        + "of your change was saved. Read it again with list_email_drafts and start from what it says now.", draftId));
  }

  /**
   * Whether a saved draft holds what was written: the storage drops a save whose
   * revision the row has already reached, and answers the row as it stands.
   *
   * @param saved the row the save answered
   * @param written the draft written
   * @return true when the row says what was written
   */
  private static boolean holds(Email saved, Email written) {
    return StringUtils.equals(saved.getSubject(), written.getSubject())
        && StringUtils.equals(bodyOf(saved), bodyOf(written))
        && addressesOf(saved.getTo()).equals(addressesOf(written.getTo()))
        && addressesOf(saved.getCc()).equals(addressesOf(written.getCc()))
        && addressesOf(saved.getBcc()).equals(addressesOf(written.getBcc()));
  }

  /**
   * A mail's HTML body, null when it has none.
   *
   * @param email the mail
   * @return its body
   */
  private static String bodyOf(Email email) {
    return email.getContent() == null ? null : email.getContent().getBody();
  }

  /**
   * A draft as the draft tools return it.
   *
   * @param draft the stored draft
   * @param withHtml whether to give its whole HTML body too
   * @return the model
   */
  private EmailDraftModel toDraftModel(Email draft, boolean withHtml) {
    return toDraftModel(draft, withHtml, null);
  }

  /**
   * The draft as the tools answer with it, with the documents a call did not attach.
   *
   * @param draft the stored draft
   * @param withHtml whether to carry the whole HTML body
   * @param refused the documents not attached, or null
   * @return the model
   */
  private EmailDraftModel toDraftModel(Email draft, boolean withHtml, List<RefusedDocumentModel> refused) {
    return new EmailDraftModel(draft.getDraftLocalId(),
                               addressesOf(draft.getTo()),
                               addressesOf(draft.getCc()),
                               addressesOf(draft.getBcc()),
                               draft.getSubject(),
                               plainTextBody(draft),
                               withHtml ? bodyOf(draft) : null,
                               draft.getMailHeaderId(),
                               draft.getDraftRevision(),
                               draft.getThreadId(),
                               StringUtils.isNotBlank(draft.getInReplyTo()),
                               lastModified(draft),
                               draftsLink(),
                               attachmentNames(draft),
                               refused);
  }

  /**
   * Refuses a call naming more documents than one call attaches, before anything is
   * saved.
   *
   * @param documentIds the ids given, possibly null
   * @throws IllegalArgumentException when there are more than
   *           {@link EmailBoxService#MAX_DOCUMENTS_PER_CALL} of them, counted as the
   *           service counts them
   */
  private static void requireDraftDocuments(List<String> documentIds) {
    if (documentIds != null && documentIds.stream()
                                          .filter(StringUtils::isNotBlank)
                                          .map(String::trim)
                                          .distinct()
                                          .count() > EmailBoxService.MAX_DOCUMENTS_PER_CALL) {
      throw new IllegalArgumentException(String.format("document_ids names more than %d documents: attach the others with "
          + "update_email_draft. Nothing was saved.", EmailBoxService.MAX_DOCUMENTS_PER_CALL));
    }
  }

  /**
   * Attaches the documents a call names to the draft it saved, and answers with the
   * draft as it then stands. Without documents, the saved draft as it is.
   * <p>
   * The draft, or its change, is saved by then, so nothing past this point answers with
   * an error: one would tell the caller the call did nothing, and a caller retrying a
   * create would make a second draft. A failure to attach is answered as the documents
   * it may have kept off the draft, with the draft read again, so its attachments say
   * which files it carries.
   *
   * @param saved the draft as the call saved it
   * @param username the user
   * @param documentIds the ids of the documents to attach, possibly null or empty
   * @return the draft, its files and the documents that were not attached
   */
  private EmailDraftModel withDocuments(Email saved, String username, List<String> documentIds) {
    if (documentIds == null || documentIds.stream().noneMatch(StringUtils::isNotBlank)) {
      return toDraftModel(saved, true);
    }
    DocumentAttachments attached;
    try {
      attached = emailBoxService.addDocumentAttachments(saved.getDraftLocalId(), username, documentIds);
    } catch (ScheduledSendConflictException e) {
      return toDraftModel(saved, true, refusedAll(documentIds, SCHEDULED_DOCUMENT_REFUSAL));
    } catch (IllegalAccessException | RuntimeException e) {
      LOG.warn("The documents named for draft {} of user {} could not be attached", saved.getDraftLocalId(), username, e);
      Email stored;
      try {
        stored = emailBoxService.getDraft(saved.getDraftLocalId(), username);
      } catch (Exception readFailure) {
        LOG.debug("Draft {} of user {} could not be read again after its documents failed",
                  saved.getDraftLocalId(),
                  username,
                  readFailure);
        return toDraftModel(saved, true, refusedAll(documentIds, UNKNOWN_DOCUMENT_REFUSAL));
      }
      return stored == null ? toDraftModel(saved, true, refusedAll(documentIds, GONE_DOCUMENT_REFUSAL))
                            : toDraftModel(stored, true, refusedAll(documentIds, FAILED_DOCUMENT_REFUSAL));
    }
    if (attached == null || attached.getDraft() == null) {
      return toDraftModel(saved, true, refusedAll(documentIds, GONE_DOCUMENT_REFUSAL));
    }
    List<RefusedDocumentModel> refused = attached.getRefused()
                                                 .stream()
                                                 .map(this::toRefusedDocumentModel)
                                                 .toList();
    return toDraftModel(attached.getDraft(), true, refused);
  }

  /**
   * Every document a call named, refused for one reason.
   *
   * @param documentIds the ids as given
   * @param reason the reason, in words
   * @return one refusal per distinct id
   */
  private static List<RefusedDocumentModel> refusedAll(List<String> documentIds, String reason) {
    return documentIds.stream()
                      .filter(StringUtils::isNotBlank)
                      .map(String::trim)
                      .distinct()
                      .map(documentId -> new RefusedDocumentModel(documentId, null, reason))
                      .toList();
  }

  /**
   * A refused document as the tools report it.
   *
   * @param refused the refusal
   * @return the model
   */
  private RefusedDocumentModel toRefusedDocumentModel(RefusedDocument refused) {
    return new RefusedDocumentModel(refused.getDocumentId(),
                                    refused.getName(),
                                    DOCUMENT_REFUSALS.getOrDefault(refused.getReason(), "The document was not attached."));
  }

  /**
   * Where the user opens their drafts in the Email app: the mailbox on its Drafts
   * folder, on this deployment's domain. Null when the user's site cannot be resolved.
   *
   * @return the link, or null
   */
  String draftsLink() {
    try {
      return StringUtils.removeEnd(CommonsUtils.getCurrentDomain(), "/")
          + EmailConnectorUtils.getEmailsLink(getCurrentUserName()) + "&folder=" + MailFolder.DRAFTS;
    } catch (RuntimeException e) {
      LOG.debug("No link to the drafts of user {}", getCurrentUserName(), e);
      return null;
    }
  }

  /**
   * Where the user opens their scheduled mails in the Email app: the mailbox on its
   * Scheduled view, on this deployment's domain (EXO-91996). Null when the user's site
   * cannot be resolved.
   *
   * @return the link, or null
   */
  String scheduledLink() {
    try {
      return StringUtils.removeEnd(CommonsUtils.getCurrentDomain(), "/")
          + EmailConnectorUtils.getEmailsLink(getCurrentUserName()) + "&folder=" + MailFolder.SCHEDULED;
    } catch (RuntimeException e) {
      LOG.debug("No link to the scheduled mails of user {}", getCurrentUserName(), e);
      return null;
    }
  }

  // ---------------------------------------------------------------------------
  // Shared-mailbox helpers (EXO-90555)
  // ---------------------------------------------------------------------------

  /**
   * The shared mailbox a {@code mailbox} argument names, or null for a blank one --
   * which alone means the user's own. A name that resolves to nothing is not found, and
   * never falls back to the user's own mailbox.
   *
   * @param mailbox the argument
   * @return the shared mailbox, null for the user's own
   * @throws ObjectNotFoundException when no accepted share of the user's has that name
   */
  private SharedMailboxEntry sharedMailbox(String mailbox) throws ObjectNotFoundException {
    if (StringUtils.isBlank(mailbox)) {
      return null;
    }
    try {
      return emailDelegationService.getSharedMailbox(getCurrentUserName(), mailbox);
    } catch (ObjectNotFoundException e) {
      throw new ObjectNotFoundException(String.format("No mailbox \"%s\" is shared with you. list_shared_mailboxes lists the ones that are; "
          + "leave mailbox empty for your own.", mailbox.trim()));
    }
  }

  /**
   * The inbox a UID-keyed tool reads and writes in: the user's own INBOX, or the shared
   * mailbox's registered inbox.
   *
   * @param share the shared mailbox, null for the user's own
   * @return the folder key
   */
  private static String inboxOf(SharedMailboxEntry share) {
    return share == null ? MailFolder.INBOX : share.folderKey();
  }

  /**
   * A folder argument as one of the listable folder names.
   *
   * @param folder the argument
   * @return INBOX (the default), SENT or ARCHIVE
   * @throws IllegalArgumentException for any other folder
   */
  private static String browsableFolder(String folder) {
    String name = StringUtils.isBlank(folder) ? MailFolder.INBOX : folder.trim().toUpperCase(Locale.ROOT);
    if (!MailFolder.INBOX.equals(name) && !MailFolder.SENT.equals(name) && !MailFolder.ARCHIVE.equals(name)) {
      throw new IllegalArgumentException("folder must be one of INBOX, SENT or ARCHIVE.");
    }
    return name;
  }

  /**
   * The key of a shared mailbox's folder that is in the user's mirror, or a refusal that
   * says so: a folder not shared, or not synced yet, is never answered as an empty one.
   *
   * @param share the shared mailbox
   * @param folderName INBOX, SENT or ARCHIVE
   * @return the folder key
   * @throws IllegalArgumentException when that folder is not available
   */
  private String mirroredFolderOrFail(SharedMailboxEntry share, String folderName) {
    String key = emailDelegationService.getMirroredFolderKey(getCurrentUserName(), share, folderName);
    if (key == null) {
      throw new IllegalArgumentException(String.format("The %s folder of %s is not available: it is not shared with you, or has not been synced yet. "
          + "This is not an empty folder; list_shared_mailboxes says which folders are available.", folderName, ownerOf(share)));
    }
    return key;
  }

  /**
   * The name of a shared mailbox's folder -- INBOX, or its role: SENT, ARCHIVE, TRASH,
   * JUNK, DRAFTS -- from its key.
   *
   * @param share the shared mailbox
   * @param folderKey the folder's key
   * @return the name, null for a folder with none of those roles
   */
  private static String folderNameIn(SharedMailboxEntry share, String folderKey) {
    if (folderKey == null) {
      return null;
    }
    if (folderKey.equals(share.folderKey())) {
      return MailFolder.INBOX;
    }
    return share.folders()
                .stream()
                .filter(folder -> folderKey.equals(folder.key()))
                .map(SharedMailboxFolder::role)
                .filter(Objects::nonNull)
                .map(FolderRole::name)
                .findFirst()
                .orElse(null);
  }

  /**
   * One mail as a tool acts on it: the folder its UID numbers it in, the UID, and the
   * local id it was named by, when it was.
   *
   * @param folderKey the folder key
   * @param uid the UID in that folder
   * @param emailId the local id, null when the mail was named by UID
   */
  private record MailRef(String folderKey, long uid, Long emailId) {
  }

  /**
   * The mail a single-mail tool acts on (EXO-90555). A UID numbers a message within one
   * folder only, so the same number names unrelated mails in INBOX, Sent and Archive,
   * and in every mailbox. Two ways to name one:
   * <ul>
   * <li>{@code email_id} -- the row's local id, unique across folders and mailboxes, read
   * through the owning lookups (the user's own mailbox, or the share named): the mail is
   * acted on in the folder it is in. A {@code mail_remote_id} given with it must be that
   * row's, or nothing is done.</li>
   * <li>{@code mail_remote_id} alone -- a mail of the user's own INBOX, the only UIDs this
   * toolset hands out ({@link #chainableUid}); refused with a {@code mailbox}, whose
   * mails are named by email_id.</li>
   * </ul>
   * Chosen over the Message-ID: a Message-ID can be missing, and is the same for the
   * copies of one mail -- in the INBOX and in Sent, in the owner's Sent and the
   * delegate's -- where the local id names one row.
   *
   * @param emailId the local id, or null
   * @param mailRemoteId the UID, or null
   * @param share the shared mailbox named, null for the user's own
   * @return the mail
   * @throws ObjectNotFoundException when no such mail is in that mailbox
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private MailRef mailOf(Long emailId, Long mailRemoteId, SharedMailboxEntry share) throws ObjectNotFoundException,
                                                                                    IllegalAccessException {
    if (emailId != null) {
      Email row = rowOf(emailId, share);
      if (mailRemoteId != null && !mailRemoteId.equals(row.getMailRemoteId())) {
        throw new IllegalArgumentException(String.format("email_id %d and mail_remote_id %d are not the same mail: nothing was done. "
            + "Pass the email_id of the mail you read.", emailId, mailRemoteId));
      }
      return new MailRef(row.getFolder(), row.getMailRemoteId(), emailId);
    }
    if (mailRemoteId == null) {
      throw new IllegalArgumentException("email_id is required: name the mail by the email_id of the mail you read.");
    }
    if (share != null) {
      throw new IllegalArgumentException("In a shared mailbox, name the mail by its email_id: a mail_remote_id alone names a mail of your own inbox.");
    }
    return new MailRef(MailFolder.INBOX, mailRemoteId, null);
  }

  /**
   * One cached mail of the mailbox named, by its local id.
   *
   * @param emailId the local id
   * @param share the shared mailbox named, null for the user's own
   * @return the row
   * @throws ObjectNotFoundException when it is not in that mailbox
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private Email rowOf(long emailId, SharedMailboxEntry share) throws ObjectNotFoundException, IllegalAccessException {
    String username = getCurrentUserName();
    Email row = share == null ? emailBoxService.getOwnMailboxEmailById(emailId, username)
                              : emailBoxService.getSharedMailboxEmailById(emailId, username, share.delegationId());
    if (row == null) {
      throw new ObjectNotFoundException(notFoundById(emailId, share));
    }
    requireOnServer(row, emailId);
    return row;
  }

  /**
   * @param row a cached mail
   * @param emailId its local id, for the message
   * @throws IllegalArgumentException when it is a draft the mail server does not hold
   */
  private static void requireOnServer(Email row, long emailId) {
    if (row.getMailRemoteId() == null) {
      throw new IllegalArgumentException(String.format("Email %d is a draft that is not on the mail server yet: this tool cannot act on it.",
                                                       emailId));
    }
  }

  /**
   * Refuse a mail the batch tools do not act on: one that is not in the inbox of the
   * mailbox named.
   *
   * @param row a cached mail
   * @param emailId its local id, for the message
   * @param share the shared mailbox named, null for the user's own
   * @throws IllegalArgumentException when it is elsewhere; nothing was done
   */
  static void requireInInbox(Email row, long emailId, SharedMailboxEntry share) {
    requireOnServer(row, emailId);
    if (!inboxOf(share).equals(row.getFolder())) {
      throw new IllegalArgumentException(String.format("Email %d is in the %s folder, not in the inbox this tool acts on: nothing was done.",
                                                       emailId,
                                                       StringUtils.defaultIfBlank(folderNameOf(row, share), "another")));
    }
  }

  /**
   * @param emailIds the local ids, or null
   * @throws IllegalArgumentException when one of them is null; nothing was done
   */
  static void requireNoNull(Collection<?> emailIds) {
    if (emailIds != null && emailIds.stream().anyMatch(Objects::isNull)) {
      throw new IllegalArgumentException("email_ids must not contain a null: nothing was done. Name each mail by the email_id of the mail you read.");
    }
  }

  /**
   * Refuse UIDs given alone for a shared mailbox, where they would name mails of the
   * user's own inbox.
   *
   * @param emailIds the local ids, or null
   * @param mailRemoteIds the UIDs, or null
   * @param share the shared mailbox named, null for the user's own
   * @throws IllegalArgumentException when they are; nothing was done
   */
  static void requireIdsInShare(Collection<?> emailIds, Collection<?> mailRemoteIds, SharedMailboxEntry share) {
    if (share != null && CollectionUtils.isEmpty(emailIds) && CollectionUtils.isNotEmpty(mailRemoteIds)) {
      throw new IllegalArgumentException("In a shared mailbox, name the mails by their email_ids: a mail_remote_id alone names a mail of your own inbox.");
    }
  }

  /**
   * Refuse UIDs that do not name the mails the local ids name.
   *
   * @param mailRemoteIds the UIDs given beside the local ids, or null
   * @param uids the UIDs of the mails the local ids name
   * @throws IllegalArgumentException when they differ; nothing was done
   */
  static void requireSameMails(Collection<Long> mailRemoteIds, Collection<Long> uids) {
    if (CollectionUtils.isNotEmpty(mailRemoteIds)
        && !mailRemoteIds.stream().filter(Objects::nonNull).collect(Collectors.toSet()).equals(Set.copyOf(uids))) {
      throw new IllegalArgumentException("email_ids and mail_remote_ids do not name the same mails: nothing was done. Pass the email_ids alone.");
    }
  }

  /**
   * The refusal of an email_id that names no mail of the mailbox, in words that say
   * which id and which mailbox -- and what an email_id is, since the likeliest wrong input
   * is a mail_remote_id passed in its place.
   *
   * @param emailId the id given
   * @param share the shared mailbox named, null for the user's own
   * @return the message
   */
  private static String notFoundById(long emailId, SharedMailboxEntry share) {
    return String.format("No email with email_id %d in %s. email_id is the local id every reading tool returns as email_id, "
        + "not the mail_remote_id numbering a mail within its folder.",
                         emailId,
                         share == null ? "your mailbox" : "the mailbox of " + ownerOf(share));
  }

  /**
   * Reads a mail where it is, and makes sure it is the one named: a row read by folder
   * and UID must be the row the local id named, or nothing is done with it.
   *
   * @param mail the mail
   * @param withAttachments whether to load its attachments
   * @param withRecipients whether to load its recipients
   * @param withProfile whether to load the profiles
   * @return the mail
   * @throws ObjectNotFoundException when it is not there
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private Email fetch(MailRef mail, boolean withAttachments, boolean withRecipients, boolean withProfile) throws ObjectNotFoundException,
                                                                                                          IllegalAccessException {
    Email email = emailBoxService.getEmailByMailRemoteIdAndUserId(mail.uid(),
                                                                  getCurrentUserName(),
                                                                  mail.folderKey(),
                                                                  withAttachments,
                                                                  withRecipients,
                                                                  withProfile,
                                                                  false);
    if (email == null) {
      throw new ObjectNotFoundException(mail.emailId() == null ? String.format("No email with mail_remote_id %d in your inbox.", mail.uid())
                                                               : String.format("Email %d is no longer where it was read.", mail.emailId()));
    }
    if (mail.emailId() != null && !mail.emailId().equals(email.getId())) {
      throw new IllegalStateException(String.format("Email %d is no longer where it was read: nothing was done.", mail.emailId()));
    }
    return email;
  }

  /**
   * The UIDs a batch tool acts on, in the inbox of the mailbox named (EXO-90555): named
   * by {@code email_ids} -- each read through the owning lookups, and each required to
   * be in that inbox, a mail of Sent or Archive being refused rather than a same-numbered
   * inbox mail acted on -- or by {@code mail_remote_ids} alone, UIDs of the user's own
   * INBOX (refused with a {@code mailbox}). Given both, they must name the same mails.
   * A null among the {@code email_ids} is refused in words; a null among the
   * {@code mail_remote_ids} beside the UIDs of the {@code email_ids} is ignored.
   *
   * @param emailIds the local ids, or null
   * @param mailRemoteIds the UIDs, or null
   * @param share the shared mailbox named, null for the user's own
   * @return the UIDs, never null
   * @throws ObjectNotFoundException when a mail is not in that mailbox
   * @throws IllegalAccessException if the user has no usable mailbox
   */
  private List<Long> inboxUidsOf(List<Long> emailIds, List<Long> mailRemoteIds, SharedMailboxEntry share) throws ObjectNotFoundException,
                                                                                                        IllegalAccessException {
    if (emailIds == null || emailIds.isEmpty()) {
      if (mailRemoteIds == null || mailRemoteIds.isEmpty()) {
        return List.of();
      }
      requireIdsInShare(emailIds, mailRemoteIds, share);
      return mailRemoteIds;
    }
    requireNoNull(emailIds);
    List<Long> uids = new ArrayList<>();
    for (Long emailId : emailIds) {
      Email row = rowOf(emailId, share);
      requireInInbox(row, emailId, share);
      uids.add(row.getMailRemoteId());
    }
    requireSameMails(mailRemoteIds, uids);
    return uids;
  }

  /**
   * The UID an answer hands out for a mail: only for a mail of the user's own INBOX, the
   * only folder a bare {@code mail_remote_id} is resolved in (EXO-90555). Any other
   * mail's UID would name an unrelated inbox mail in the write tools; it is named by its
   * email_id instead.
   *
   * @param email the mail
   * @param share the shared mailbox it was read from, null for the user's own
   * @return the UID, or null
   */
  private static Long chainableUid(Email email, SharedMailboxEntry share) {
    return share == null && MailFolder.INBOX.equals(email.getFolder()) ? email.getMailRemoteId() : null;
  }

  /**
   * The name of the folder a mail is in, as the answers give it: a role name, never an
   * internal folder key -- null for a folder of the user's own with no role.
   *
   * @param email the mail
   * @param share the shared mailbox it was read from, null for the user's own
   * @return INBOX, SENT, ARCHIVE, DRAFTS, TRASH, JUNK..., or null
   */
  private static String folderNameOf(Email email, SharedMailboxEntry share) {
    if (share != null) {
      return folderNameIn(share, email.getFolder());
    }
    return email.getFolder() == null || MailFolder.isCustom(email.getFolder()) ? null : email.getFolder();
  }

  /**
   * The shape an {@code identity} argument asks a mail to go out under (EXO-90585): null
   * -- the user's own name -- for {@value #IDENTITY_ME} and for an empty argument, which
   * the approval card shows empty and which says "your own" there; {@link SendMode#ON_BEHALF}
   * for {@value #IDENTITY_OWNER_ON_BEHALF}; {@link SendMode#AS} for {@value #IDENTITY_OWNER}.
   * <p>
   * The card the user approves is drawn from the tool's arguments before the tool runs,
   * and shows this word as given. So the word must be exactly one of the three -- no
   * other spelling, no mode name, nothing the card would show one way and this read
   * another -- and an owner's word needs a shared mailbox, whose owner it names: without
   * one there is no owner, and the mail is never sent in the user's name instead. What
   * the owner allows is not decided here: the service checks the word against her
   * consent on the share's row when the mail is sent ({@link #send}).
   *
   * @param identity the argument
   * @param share the shared mailbox the mail is sent from, null for the user's own
   * @return the shape, null for the user's own name
   * @throws IllegalArgumentException when the word is not one of the three, or names the
   *           owner with no shared mailbox; nothing has been sent
   */
  static SendMode sendModeOf(String identity, SharedMailboxEntry share) {
    if (StringUtils.isBlank(identity) || IDENTITY_ME.equals(identity)) {
      return null;
    }
    SendMode mode;
    if (IDENTITY_OWNER_ON_BEHALF.equals(identity)) {
      mode = SendMode.ON_BEHALF;
    } else if (IDENTITY_OWNER.equals(identity)) {
      mode = SendMode.AS;
    } else {
      throw new IllegalArgumentException(String.format("Nothing was sent: identity must be %s, %s or %s, exactly; it was \"%s\".",
                                                       IDENTITY_ME,
                                                       IDENTITY_OWNER_ON_BEHALF,
                                                       IDENTITY_OWNER,
                                                       identity));
    }
    if (share == null) {
      throw new IllegalArgumentException(String.format("Nothing was sent: identity %s names the owner of a shared mailbox, and no "
          + "mailbox was given. Pass the shared mailbox the mail is sent from, or leave identity empty to send it in the user's "
          + "own name -- and ask the user to approve again with what you pass shown.", identity));
    }
    return mode;
  }

  /**
   * Sends through the service, from the shared mailbox when one is named, and says what
   * became of the owner's copy. In the user's own name, the service's 3-argument send,
   * which cannot write in anyone else's (EXO-90583); in the owner's name, the
   * 4-argument one, whose guard checks the shape against the owner's consent on the
   * share's row before anything is built -- the owner's address and name come from
   * that row, never from the agent (EXO-90585).
   *
   * @param email the mail
   * @param username the sender
   * @param share the shared mailbox, null for the user's own
   * @param mode the owner's-name shape from {@link #sendModeOf}, null for the user's own
   *          name
   * @return a sentence about the owner's copy, empty for the user's own mailbox
   * @throws ObjectNotFoundException when the share is not the sender's
   * @throws IllegalAccessException if the user may not send, or the owner does not let
   *           them write in her name in that shape
   * @throws IllegalArgumentException when the shape cannot be used now; nothing was sent
   */
  private String send(Email email, String username, SharedMailboxEntry share, SendMode mode) throws ObjectNotFoundException,
                                                                                            IllegalAccessException {
    if (share == null) {
      emailBoxService.sendEmail(email, username);
      return "";
    }
    OwnerCopy copy;
    try {
      copy = mode == null ? emailBoxService.sendEmail(email, username, share.delegationId())
                          : emailBoxService.sendEmail(email, username, share.delegationId(), mode.name());
    } catch (DelegationRevokedException e) {
      throw refusedIn(share, "send from it", e);
    } catch (SendModeMissingException e) {
      IllegalAccessException refusal = new IllegalAccessException(identityRefusal(share, e.getRequested(), e.getMessage()));
      refusal.initCause(e);
      throw refusal;
    } catch (SendModeUnavailableException e) {
      throw new IllegalArgumentException(identityRefusal(share, mode, e.getMessage()), e);
    }
    if (copy == OwnerCopy.FILED) {
      return String.format(" A copy was filed in the Sent folder of %s.", ownerOf(share));
    } else if (copy == OwnerCopy.FAILED) {
      return String.format(" The copy in the Sent folder of %s could not be filed; the mail itself was sent.", ownerOf(share));
    }
    return String.format(" No copy was filed in the Sent folder of %s: filing there is not shared with you, or is switched off.",
                         ownerOf(share));
  }

  /**
   * A refusal in a shared mailbox, in words that name it.
   *
   * @param share the shared mailbox, null for the user's own
   * @param action what was refused, as "archive its mail"
   * @param cause the service's refusal
   * @return the exception to throw
   */
  private static IllegalAccessException refusedIn(SharedMailboxEntry share, String action, Exception cause) {
    String message;
    if (share == null) {
      message = cause.getMessage();
    } else if (cause instanceof DelegationRevokedException) {
      message = String.format("The mailbox of %s is no longer shared with you: nothing was done.", ownerOf(share));
    } else {
      message = String.format("Your access to the mailbox of %s does not allow you to %s: nothing was done.", ownerOf(share), action);
    }
    IllegalAccessException refusal = new IllegalAccessException(message);
    refusal.initCause(cause);
    return refusal;
  }

  /**
   * The owner of a shared mailbox, as the answers name them: their name and address.
   *
   * @param share the shared mailbox
   * @return the name
   */
  private static String ownerOf(SharedMailboxEntry share) {
    String name = StringUtils.defaultIfBlank(share.ownerFullName(), share.ownerMailbox());
    return name == null || name.equalsIgnoreCase(share.ownerMailbox()) ? name : name + " (" + share.ownerMailbox() + ")";
  }

  /**
   * Why a mail could not go out in the owner's name, in words an agent can act on and
   * pass on (EXO-90585): the service's refusal code, turned into its cause and what may
   * still be done -- always in the user's own name at most, and only once the user
   * approved that again, never by the agent's own choice. Nothing was sent.
   *
   * @param share the shared mailbox
   * @param mode the shape asked for
   * @param code the service's message code
   * @return the sentence
   */
  private static String identityRefusal(SharedMailboxEntry share, SendMode mode, String code) {
    String owner = ownerOf(share);
    String shape = mode == SendMode.AS ? "as them" : "on their behalf";
    String cause;
    if (code != null && code.startsWith(SendModeMissingException.CODE_PREFIX)) {
      cause = String.format("%s does not let you write %s", owner, shape);
      if (mode == SendMode.AS && share.sendModes().contains(SendMode.ON_BEHALF)) {
        cause += String.format(" (they let you write on their behalf: identity %s)", IDENTITY_OWNER_ON_BEHALF);
      }
    } else if (EmailDelegationService.SEND_MODE_DISABLED_MESSAGE.equals(code)) {
      cause = "writing in another person's name is switched off by the administrator";
    } else if (EmailDelegationService.SEND_MODE_UNSUPPORTED_MESSAGE.equals(code)) {
      cause = String.format("the mail server of %s does not accept a mail written %s: the administrator has not declared it",
                            owner,
                            shape);
    } else if (SendModeUnavailableException.REFUSED_BY_SERVER.equals(code)) {
      cause = String.format("the mail server of %s refused a mail in their name; they must give their consent again before a mail "
          + "can go out in their name", owner);
    } else {
      cause = String.format("the mail cannot go out in the name of %s (%s)", owner, code);
    }
    return String.format("Nothing was sent: %s. It can be sent in the user's own name instead (identity %s) -- ask the user, "
        + "and have them approve again with that identity shown.", cause, IDENTITY_ME);
  }

  /**
   * " from the mailbox of X" for a shared mailbox, and in whose name the mail left
   * (EXO-90585): the user's own address, on behalf of X, or as X. Nothing for the user's
   * own mailbox, where it can only be their own name.
   *
   * @param share the shared mailbox, null for the user's own
   * @param mode the shape the mail went out under, null for the user's own name
   * @return the phrase
   */
  private static String fromMailbox(SharedMailboxEntry share, SendMode mode) {
    if (share == null) {
      return "";
    }
    String owner = ownerOf(share);
    String fromOwnersMailbox = " from the mailbox of " + owner;
    if (mode == SendMode.ON_BEHALF) {
      return fromOwnersMailbox + ", sent on behalf of " + owner + ": it shows them as its author and you as its sender";
    } else if (mode == SendMode.AS) {
      return fromOwnersMailbox + ", sent as " + owner + ": it shows them as its author and does not name you";
    }
    return fromOwnersMailbox + ", sent from your own address";
  }

  /**
   * " in the mailbox of X" for a shared mailbox, nothing for the user's own.
   *
   * @param share the shared mailbox, null for the user's own
   * @return the phrase
   */
  private static String inMailboxPhrase(SharedMailboxEntry share) {
    return share == null ? "" : " in the mailbox of " + ownerOf(share);
  }

  /**
   * " (in the mailbox of X)" appended to an outcome sentence, nothing for the user's own.
   *
   * @param share the shared mailbox, null for the user's own
   * @return the suffix
   */
  private static String inMailbox(SharedMailboxEntry share) {
    return share == null ? "" : " (in the mailbox of " + ownerOf(share) + ")";
  }
}
