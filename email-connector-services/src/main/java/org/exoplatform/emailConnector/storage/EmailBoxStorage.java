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
package org.exoplatform.emailConnector.storage;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.mail.internet.InternetAddress;

import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import org.exoplatform.commons.file.model.FileInfo;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.commons.utils.IOUtil;
import org.exoplatform.emailConnector.constant.SearchAttachmentType;
import org.exoplatform.emailConnector.dao.EmailAttachmentDAO;
import org.exoplatform.emailConnector.dao.EmailBoxDAO;
import org.exoplatform.emailConnector.dao.EmailOrphanFileDAO;
import org.exoplatform.emailConnector.dao.EmailThreadAiSummaryDAO;
import org.exoplatform.emailConnector.entity.EmailAttachmentEntity;
import org.exoplatform.emailConnector.entity.EmailBoxEntity;
import org.exoplatform.emailConnector.entity.EmailOrphanFileEntity;
import org.exoplatform.emailConnector.entity.EmailThreadAiSummaryEntity;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;
import org.exoplatform.emailConnector.model.DraftState;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.FolderMessageCounts;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.ReadReceiptState;
import org.exoplatform.emailConnector.model.ThreadFingerprint;
import org.exoplatform.emailConnector.model.ThreadSummary;
import org.exoplatform.emailConnector.plugin.EmailCategoryPlugin;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.emailConnector.utils.EmailMessageKindUtils;
import org.exoplatform.emailConnector.utils.EmailThreadingUtils;

import io.meeds.social.category.model.CategoryObject;
import io.meeds.social.category.service.CategoryLinkService;
import lombok.SneakyThrows;

/**
 * Storage service to access / load and save email box. This service will be
 * used, as well, to convert from JPA entity to DTO.
 */
@Component
public class EmailBoxStorage {

  // Largest IN list issued in one statement. Oracle refuses past 1000 literals (ORA-01795);
  // the margin leaves room for the other bound parameters of the same query.
  private static final int    IN_CLAUSE_MAX_SIZE = 900;

  // The width of EMAIL_BOX.BOUNCED_RECIPIENTS (changeset 1.0.0-exo-91995-01).
  private static final int    BOUNCED_RECIPIENTS_MAX_LENGTH = 1000;

  // How much of a body is parsed to build a list excerpt, and how much of the resulting
  // text is kept. See excerptOf.
  private static final int    EXCERPT_SOURCE_LENGTH = 4000;

  private static final int    EXCERPT_MAX_LENGTH    = 300;
  // What a missing display name looked like for as long as the writers concatenated
  // one: the word itself, in the name half of a stored name,address pair. The writers
  // no longer produce it; the rows that already hold it are still being read every
  // day, which is why it is also a value the READERS know by name.
  private static final String NULL_NAME                   = "null";

  // What a file is called and what it is declared as when whatever it came from says
  // neither. Both are load-bearing rather than cosmetic: a blank name reaches the
  // Content-Disposition of the message that is eventually sent, and a blank content
  // type reaches the data handler, which is a difference the recipient sees.
  private static final String DEFAULT_ATTACHMENT_NAME      = "attachment";

  private static final String DEFAULT_ATTACHMENT_MIME_TYPE = "application/octet-stream";

  /** The most matches the "/mail" link picker is given in one page. */
  public static final int           MAX_LINK_RESULTS        = 20;

  /** The longest keyword the "/mail" link picker searches, longer ones are cut. */
  public static final int           MAX_LINK_KEYWORD_LENGTH = 100;

  /**
   * The folders the "/mail" link picker never offers: a draft is not a mail yet,
   * and Trash and Junk are the mail the user or the server threw away.
   */
  public static final List<String>  LINK_EXCLUDED_FOLDERS   = List.of(MailFolder.DRAFTS, MailFolder.TRASH, MailFolder.JUNK);

  /** The escape character of the link picker's {@code LIKE} pattern. */
  private static final String       LIKE_ESCAPE             = "!";

  private static final Log    LOG                          = ExoLogger.getLogger(EmailBoxStorage.class);

  /** How many drafts one read names at most: Oracle takes 1000 values in an IN list. */
  private static final int    MAX_DRAFTS_PER_QUERY         = 500;

  /**
   * How many unread-row ids go into one category lookup of
   * {@link #getUnreadInboxCategoryIds}: bounded so the {@code IN} list social builds
   * from them stays a bounded statement whatever the size of the inbox.
   */
  static final int            CATEGORY_LOOKUP_SLICE = 500;

  @Autowired
  private EmailBoxDAO         emailBoxDao;

  @Autowired
  private EmailAttachmentDAO  emailAttachmentDAO;

  @Autowired
  private EmailOrphanFileDAO  emailOrphanFileDAO;

  @Autowired
  private EmailThreadAiSummaryDAO emailThreadAiSummaryDAO;

  @Autowired
  private CategoryLinkService categoryLinkService;

  @Autowired
  private FileService         fileService;

  @Autowired
  private UploadService       uploadService;

  public Email createEmail(Email email) {
    if (email == null) {
      throw new IllegalArgumentException("email is mandatory");
    }
    EmailBoxEntity emailBoxEntity = toEntity(email);
    emailBoxEntity = emailBoxDao.save(emailBoxEntity);
    return fromEntity(emailBoxEntity, false, false, null, null, true, false);
  }

  /**
   * Writes the row of a new message and nothing else: unlike {@link #createEmail}, it does
   * not map it back, which asks the category service. For a caller holding a transaction.
   *
   * @param email the message
   * @return the row
   */
  public EmailBoxEntity createRow(Email email) {
    return emailBoxDao.save(toEntity(email));
  }

  public void markEmailAsNotRecent(Long mailRemoteId, String userId, String folder) {
    emailBoxDao.markEmailAsNotRecent(mailRemoteId, userId, folder);
  }

  /**
   * Clears the recent flag of all the given messages in one statement — the bulk
   * companion of {@link #markEmailAsNotRecent}, introduced when the sync stopped
   * issuing one UPDATE per already-known message. No-op on an empty list, so a
   * steady-state sync touches nothing.
   * <p>
   * Issued in slices: this list is bounded by the mailbox cache size, whose default is now
   * 1000 and which administrators may raise to 5000, and Oracle rejects an {@code IN} list of
   * more than 1000 literals (ORA-01795). A first sync of a full cache would otherwise fail the
   * whole run on the very statement added to make bulk syncs cheaper.
   *
   * @param mailRemoteIds the IMAP UIDs whose recent flag must be cleared
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   */
  public void markEmailsAsNotRecent(List<Long> mailRemoteIds, String userId, String folder) {
    if (mailRemoteIds == null || mailRemoteIds.isEmpty()) {
      return;
    }
    for (int start = 0; start < mailRemoteIds.size(); start += IN_CLAUSE_MAX_SIZE) {
      int end = Math.min(start + IN_CLAUSE_MAX_SIZE, mailRemoteIds.size());
      emailBoxDao.markEmailsAsNotRecent(mailRemoteIds.subList(start, end), userId, folder);
    }
  }

  /**
   * The light view of a folder the sync reconcile runs on: each cached row's id,
   * IMAP UID, threading state and flags — no body, no attachments join, no
   * category-link lookup. The full {@link #getEmails(String, String)} load was one
   * of the two dominant costs of a sync that found nothing new: at 5000 cached
   * messages it pulled every BODY CLOB through the persistence layer and ran one
   * category-link query per row, none of which the sync ever read. Category ids
   * are resolved lazily, only for the rows actually being deleted (see the
   * service's delete path). Ordered newest-first, which cleanupObsoleteEmails
   * relies on to trim the cache overflow off the end.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return light {@link Email} DTOs (body, recipients and category ids left null),
   *         newest first
   */
  public List<Email> getSyncEmails(String userId, String folder) {
    return emailBoxDao.findSyncViewByUserIdAndFolder(userId, folder).stream().map(row -> {
      Email email = new Email();
      email.setId((Long) row[0]);
      email.setMailRemoteId((Long) row[1]);
      email.setThreadId((String) row[2]);
      email.setThreadIndexRoot((String) row[3]);
      email.setRead(Boolean.TRUE.equals(row[4]));
      email.setRecent(Boolean.TRUE.equals(row[5]));
      email.setStarred(Boolean.TRUE.equals(row[6]));
      // Carried by the light view because the sync's cleanup has to be able to tell a
      // draft the user is still writing from a message the server no longer has — and
      // "not in the server window" looks identical for the two. See
      // EmailBoxService#cleanupObsoleteEmails.
      email.setDraftState((DraftState) row[7]);
      // And the handle every write to a draft is addressed by, since the Drafts folder
      // joined the sync: a draft whose server copy vanished has to be put back to a
      // state that will re-upload, and the row id and the UID are both unusable for
      // that (the UID moves whenever a draft is re-appended, and the storage layer's
      // draft writes deliberately go by local id).
      email.setDraftLocalId((String) row[8]);
      // And the read-receipt request with its answer (EXO-90435), so the reconcile
      // mirrors the server's $MDNSent onto the pending requests only.
      email.setReadReceiptRequested(Boolean.TRUE.equals(row[9]));
      email.setReadReceiptState((ReadReceiptState) row[10]);
      // And who the row says wrote it, so the reconcile can tell a row whose server copy
      // names no author from one that is blank already, with no statement for the latter.
      email.setSender(toLightSender((String) row[11]));
      email.setUserId(userId);
      email.setFolder(folder);
      return email;
    }).toList();
  }

  /**
   * Which of some drafts still wait in the user's Drafts folder, neither sent, deleted
   * nor scheduled (EXO-98147).
   *
   * @param userId the mailbox owner
   * @param draftLocalIds the drafts' handles
   * @return the handles of those that wait there, in the given order
   */
  public List<String> getUnscheduledDraftIds(String userId, Collection<String> draftLocalIds) {
    if (draftLocalIds == null || draftLocalIds.isEmpty()) {
      return List.of();
    }
    List<String> asked = draftLocalIds.stream().distinct().toList();
    Set<String> waiting = new HashSet<>();
    for (int from = 0; from < asked.size(); from += MAX_DRAFTS_PER_QUERY) {
      waiting.addAll(emailBoxDao.findUnscheduledDraftLocalIds(userId,
                                                              MailFolder.DRAFTS,
                                                              asked.subList(from, Math.min(asked.size(), from + MAX_DRAFTS_PER_QUERY))));
    }
    return asked.stream().filter(waiting::contains).toList();
  }

  /**
   * A draft by the composer's own handle on it, loaded in full (body and
   * recipients) because every caller either resumes it in the composer or rebuilds
   * the MIME message from it.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @return the draft, or null when the user has no draft under that id
   */
  public Email getDraftByLocalId(String userId, String draftLocalId) {
    if (StringUtils.isBlank(draftLocalId)) {
      return null;
    }
    List<EmailBoxEntity> entities = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    return entities.isEmpty() ? null : fromEntity(entities.get(0), true, false, userId, null, true, false);
  }

  /**
   * Writes a draft: a new row the first time, an in-place update of the same row
   * every time after. This is deliberately NOT {@link #createEmail(Email)} with an
   * id set. createEmail builds a whole entity out of a DTO and hands it to
   * {@code save}, which on an existing id becomes a merge that overwrites every
   * column with whatever the DTO happened to carry — fine for the sync, which owns
   * the entire row it just built from a server message, and wrong for a draft,
   * whose row also carries columns the composer knows nothing about (the thread it
   * was merged into, its Message-ID, the IMAP UID of the copy on the server). So
   * the existing row is loaded and only the fields a draft edit can legitimately
   * change are applied.
   * <p>
   * The revision guard lives here rather than in the service because it is a
   * property of the row, not of the caller: an autosave that arrives carrying a
   * revision the row has already reached is a request from a moment the user has
   * typed past, and applying it would revert their newest sentence. It is dropped,
   * and the row as it stands is returned, marked {@code changedElsewhere}, so the
   * caller can see what won (EXO-98514). A caller that always sends the revision it read
   * plus one is therefore dropped whenever somebody else wrote the draft since.
   * <p>
   * This method is the EDIT path only. Recording where an uploaded copy landed is
   * {@link #markDraftUploaded}, and it is deliberately not the same call: that write
   * carries no new text and must not look like an edit that has arrived too late.
   *
   * @param draft the draft to write; no matching row means a first save
   * @return the row as it now stands — the incoming draft when it was applied, the
   *         stored one when an out-of-order save was dropped
   */
  public Email saveDraft(Email draft) {
    if (draft == null || StringUtils.isBlank(draft.getDraftLocalId())) {
      throw new IllegalArgumentException("draftLocalId is mandatory");
    }
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(draft.getUserId(), draft.getDraftLocalId(), MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return createEmail(draft);
    }
    EmailBoxEntity entity = existing.get(0);
    Long storedRevision = entity.getDraftRevision();
    Long incomingRevision = draft.getDraftRevision();
    if (storedRevision != null && incomingRevision != null && incomingRevision <= storedRevision) {
      Email asItStands = fromEntity(entity, true, false, draft.getUserId(), null, true, false);
      asItStands.setChangedElsewhere(true);
      return asItStands;
    }
    entity.setSubject(draft.getSubject());
    entity.setBody(draft.getContent() != null ? draft.getContent().getBody() : null);
    // Written with the body, because it describes that body and nothing else. This
    // path is the one that does NOT go through toEntity — it mutates the loaded row
    // column by column — so a column left out here is a column that only the very
    // first save of a draft ever writes, the first being the one that goes through
    // createEmail. The body is replaced on every autosave; the answer about its
    // format has to be replaced with it, or the row keeps describing text it no
    // longer holds.
    entity.setHtml(draft.getContent() != null ? draft.getContent().isHtml() : null);
    entity.setTo(toRecipientsString(draft.getTo()));
    entity.setCc(toRecipientsString(draft.getCc()));
    entity.setBcc(toRecipientsString(draft.getBcc()));
    entity.setReceivedDate(draft.getReceivedDate());
    entity.setDraftState(draft.getDraftState());
    entity.setDraftRevision(incomingRevision);
    entity.setDraftUpdatedDate(draft.getDraftUpdatedDate());
    // The author's read-receipt choice travels with every save of the text: this path
    // mutates the row column by column, so a column left out here would only ever be
    // written by the first save (EXO-90435).
    entity.setReadReceiptRequested(draft.isReadReceiptRequested());
    // DRAFT_DELEGATION_ID is deliberately not written here (EXO-90595): the mailbox a
    // draft belongs to is settled by its first save, and an edit never moves it.
    // DRAFT_SEND_MODE is (EXO-90584): the name the draft goes out in is the writer's to
    // change until it is sent, and the service hands over the one to keep.
    entity.setDraftSendMode(draft.getSendMode());
    return saveDraftRow(entity, draft.getUserId());
  }

  /**
   * Writes a draft row that was loaded, mutated, and is being stored again — and
   * maps the answer from the instance that was LOADED, deliberately not from the one
   * {@code save} hands back.
   * <p>
   * The three draft writers below all have that shape, and all three used to map
   * {@code save}'s return value. Doing so threw "failed to lazily initialize a
   * collection of role: EmailBoxEntity.attachments - no Session" on every write to an
   * existing draft — which is to say on every autosave after the very first, the first
   * one going through {@link #createEmail} instead. The composer keeps the text on
   * screen through a failed save, so this was a 500 that told the user their words
   * were safe while nothing was being stored.
   * <p>
   * Why the returned instance cannot be mapped: nothing in this class is
   * {@code @Transactional}, so each DAO call runs and commits in a transaction of its
   * own. The entity the caller loaded is therefore detached by the time it gets here,
   * and {@code save} on a detached instance that has an id is a MERGE — it returns a
   * different, managed instance, whose attachments collection is a fresh uninitialised
   * proxy, and whose session closes as {@code save} returns. The first touch of that
   * collection, which is the first thing the mapper does, has no session left to load
   * it in. This is also why the fetch join added to
   * {@link EmailBoxDAO#findByUserIdAndDraftLocalIdWithAttachments} did not settle it:
   * the join initialises the collection of the instance it returns, and that is not
   * the instance the answer was being built from.
   * <p>
   * The instance passed in is that one, its collection initialised by the fetch join,
   * and an already-initialised collection reads fine detached. What it maps is exactly
   * what was written: the merge copies these very values into the row, and no column
   * here is generated or defaulted on write (no {@code @Version}, no lifecycle
   * callback), so there is nothing the database knows about this row that this
   * instance does not.
   * <p>
   * The alternative was to make these writes {@code @Transactional}, which would also
   * work — the fetch and the merge would then share a persistence context, and the
   * merged instance would still be attached while it is mapped. It was not taken:
   * {@link #fromEntity} calls out to {@link CategoryLinkService}, another domain's
   * service against another schema, and that would put a foreign call inside our write
   * transaction and hold the transaction open across it — to lazily re-load a
   * collection this method is already holding. The revision guard's early return in
   * {@link #saveDraft} has always mapped from the loaded instance, for the same reason;
   * this makes the other paths agree with it.
   *
   * @param entity the loaded, mutated draft row
   * @param userId the mailbox owner
   * @return the row as it now stands
   */
  private Email saveDraftRow(EmailBoxEntity entity, String userId) {
    emailBoxDao.save(entity);
    return fromEntity(entity, true, false, userId, null, true, false);
  }

  /**
   * Records that a draft's text now also lives on the server, under a given IMAP
   * UID — the upload path's bookkeeping, and the only place a draft becomes
   * {@link DraftState#SYNCED}.
   * <p>
   * It applies only if the row is still at the revision that was uploaded. The
   * service holds the draft's lock across the whole upload, so in practice nothing
   * can have moved; the check is here anyway because the consequence of being wrong
   * is precisely the failure this feature exists to prevent — a row marked as
   * safely on the server while carrying a sentence that was never sent up. If the
   * revision has moved, the UID is written anyway and the state stays whatever it
   * was, so the next push still runs.
   * <p>
   * That the UID is written unconditionally is load-bearing rather than incidental,
   * and the service side of it is worth stating here because the two halves are far
   * apart: the copy that was just appended is real, and this row is the only record
   * of where it is. Keeping the number is what lets the next push remove it. The
   * service therefore reads the UID, and not the state, to decide whether there is a
   * copy to remove — it once read the state, and a row left LOCAL_ONLY by exactly
   * this branch had its copy skipped and duplicated on the next push.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param mailRemoteId the IMAP UID of the copy just appended
   * @param uploadedRevision the revision whose text was uploaded
   * @return the row as it now stands, or null when there is no such draft
   */
  public Email markDraftUploaded(String userId, String draftLocalId, long mailRemoteId, Long uploadedRevision) {
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return null;
    }
    EmailBoxEntity entity = existing.get(0);
    entity.setMailRemoteId(mailRemoteId);
    if (Objects.equals(entity.getDraftRevision(), uploadedRevision)) {
      entity.setDraftState(DraftState.SYNCED);
    }
    return saveDraftRow(entity, userId);
  }

  /**
   * Moves a draft's state and nothing else — the send path's claim on the row
   * ({@link DraftState#SENDING}) and the release of that claim when the send comes
   * back refused.
   * <p>
   * Deliberately not routed through {@link #saveDraft}: this write carries no text
   * at all, so passing it through the edit path would make it subject to the
   * revision guard and be dropped as an out-of-order save — and a send claim that
   * can be silently dropped is not a claim. The same reasoning as
   * {@link #markDraftUploaded}, for the same reason.
   * <p>
   * It writes no revision either, so a state change never makes an autosave the
   * user has since typed look stale.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param draftState the state to move the row to
   * @return the row as it now stands, or null when there is no such draft
   */
  public Email updateDraftState(String userId, String draftLocalId, DraftState draftState) {
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return null;
    }
    EmailBoxEntity entity = existing.get(0);
    entity.setDraftState(draftState);
    return saveDraftRow(entity, userId);
  }

  /**
   * Cuts a draft loose from a server copy that is no longer there: back to
   * {@link DraftState#LOCAL_ONLY}, with the UID cleared.
   * <p>
   * Its own call for the same reason {@link #markDraftUploaded} and
   * {@link #updateDraftState} are: it carries no text, so routing it through
   * {@link #saveDraft} would put it under the revision guard and let it be dropped
   * as a late save — and this write is precisely the one that must not be lost, or
   * the next upload would try to remove a copy that does not exist and leave the
   * user's unsaved words on this side of a mailbox that no longer knows about them.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   */
  public void detachDraftFromServerCopy(String userId, String draftLocalId) {
    if (StringUtils.isBlank(draftLocalId)) {
      return;
    }
    emailBoxDao.detachDraftFromServerCopy(userId, draftLocalId, DraftState.LOCAL_ONLY, MailFolder.DRAFTS);
  }

  /**
   * Writes a file the user attached to a draft: the bytes into the platform's file
   * store, then a row of {@code EMAIL_ATTACHMENTS} pointing at it.
   * <p>
   * The row is written through {@link EmailAttachmentDAO} DIRECTLY, and never by
   * adding to the draft entity's {@code attachments} collection and saving the draft.
   * That is not a style preference, it is the defect this branch has already shipped
   * once: nothing in this class is {@code @Transactional}, so the draft entity is
   * detached by the time it gets here, {@code save} on it is a MERGE returning a
   * different instance whose collection is an uninitialised proxy over a session that
   * closes as it returns, and the first read of that collection throws. It also would
   * not work for a second reason — the collection is {@code cascade = PERSIST}, so
   * adding to it persists the new element but REMOVING from it persists nothing at
   * all, and the detach below would silently do nothing.
   * <p>
   * The draft's own row is touched separately, by {@link #touchDraft}, and that is
   * load-bearing: a draft that has already been uploaded skips its next upload when
   * nothing has changed, so a file attached without stepping the revision would be
   * accepted by a synced draft and then never sent. Attaching IS an edit.
   * <p>
   * Order: the file first, the row second, the draft's revision last. A failure part
   * way through leaves at worst a stored file nothing references — which the orphan
   * marker exists to describe, and which is the direction to fail in. The reverse
   * would leave a row pointing at a file that was never written, which every reader
   * would then have to handle.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param uploadId the commons upload the browser produced
   * @param name the file name to show and to send it under
   * @param mimeType its content type, as the client declared it
   * @return the stored attachment, or null when the user has no such draft or the
   *         upload is gone
   */
  public EmailAttachment addDraftAttachment(String userId, String draftLocalId, String uploadId, String name, String mimeType) {
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return null;
    }
    EmailBoxEntity draft = existing.get(0);
    UploadResource uploadResource = uploadService.getUploadResource(uploadId);
    if (uploadResource == null || uploadResource.getStoreLocation() == null) {
      // Expired, already consumed, or never there. Not an incident and not something
      // to fail the draft over: the user's words are stored, only their file is not.
      LOG.warn("Upload {} is gone; nothing was attached to the draft of user {}", uploadId, userId);
      return null;
    }
    byte[] bytes = readUpload(uploadResource);
    if (bytes == null) {
      return null;
    }
    return writeDraftAttachmentRow(draft,
                                   userId,
                                   draftLocalId,
                                   StringUtils.defaultIfBlank(name, uploadResource.getFileName()),
                                   mimeType,
                                   bytes);
  }

  /**
   * Puts a file the user never uploaded onto a draft: bytes this side already holds,
   * copied out of somewhere else and given to the draft as its own.
   * <p>
   * What that "somewhere else" is, is a message being FORWARDED — a file that arrived
   * on someone else's mail, which the forward has to carry. The row it produces is
   * indistinguishable from one {@link #addDraftAttachment} writes, and that is the
   * point: from here on the size cap, the chip, the removal, the send's part builder
   * and the orphan bookkeeping are all the code that already exists, with no second
   * notion of a forwarded file anywhere.
   * <p>
   * <b>A copy per forward, never a share.</b> The bytes are written to the file store
   * again rather than pointing a second row at the file some other draft already owns.
   * Sharing would be cheaper and would corrupt both: taking the chip off one draft
   * records that file as unreferenced ({@link #removeDraftAttachment}), and a later
   * sweep would then free it under the draft that still shows it. Forwarding the same
   * message twice therefore produces two independent files, and removing either leaves
   * the other whole.
   * <p>
   * <b>No MIME part path</b>, the same as an uploaded file and for the reason
   * {@link #materializeDraftAttachment} sets out at length: a path is read against the
   * message the row's draft points at, and this file came from a DIFFERENT message
   * entirely — so a path kept here would be resolved against the draft's own copy and
   * answer with whatever happens to sit at that index.
   * <p>
   * The draft IS touched, unlike a materialization: this is a new file on the draft,
   * exactly as if the user had attached it, so a draft already synced has to notice
   * and re-upload. A forward that did not step the revision would be accepted by a
   * synced draft and then sent without the files it shows.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param name the file name to show and to send it under
   * @param mimeType its content type, as the message it came from declared it
   * @param bytes its content
   * @return the attachment as stored, or null when the user has no such draft, no
   *         bytes were offered, or the file store wrote nothing
   */
  public EmailAttachment copyDraftAttachment(String userId, String draftLocalId, String name, String mimeType, byte[] bytes) {
    if (bytes == null) {
      return null;
    }
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return null;
    }
    return writeDraftAttachmentRow(existing.get(0), userId, draftLocalId, name, mimeType, bytes);
  }

  /**
   * The one place a draft's own file is written: the bytes into the platform's file
   * store, then a row of {@code EMAIL_ATTACHMENTS} pointing at it, then the draft's
   * revision.
   * <p>
   * Shared by the upload path and the forward path deliberately. The branch has already
   * paid once for two implementations of one idea — {@code attachmentBodyPart} exists
   * because the send and the draft push had drifted apart — and a second writer here
   * would be the same mistake in the same place: the row's shape (no part path, a
   * defaulted name and content type, a denormalised size) and the stepped revision are
   * not incidental details, they are what makes every reader downstream work.
   * <p>
   * Order: the file first, the row second, the draft's revision last. A failure part
   * way through leaves at worst a stored file nothing references — which the orphan
   * marker exists to describe, and which is the direction to fail in. The reverse would
   * leave a row pointing at a file that was never written, which every reader would
   * then have to handle.
   * <p>
   * The row goes in through {@link EmailAttachmentDAO} directly and never by adding to
   * the draft entity's collection, for the reason {@link #addDraftAttachment} gives:
   * nothing in this class is {@code @Transactional}, so that collection is an
   * uninitialised proxy over a closed session.
   *
   * @param draft the draft entity the row belongs to
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param name the file name, already resolved by the caller
   * @param mimeType its content type
   * @param bytes its content
   * @return the attachment as stored, or null when the file store wrote nothing
   */
  private EmailAttachment writeDraftAttachmentRow(EmailBoxEntity draft,
                                                  String userId,
                                                  String draftLocalId,
                                                  String name,
                                                  String mimeType,
                                                  byte[] bytes) {
    String fileName = StringUtils.defaultIfBlank(name, DEFAULT_ATTACHMENT_NAME);
    Long fileId = saveAttachmentFileItem(bytes, fileName, mimeType);
    if (fileId == null) {
      return null;
    }
    EmailAttachmentEntity attachment = new EmailAttachmentEntity();
    attachment.setEmail(draft);
    // No MIME part path: this file is not part of any message yet. See changeset
    // 1.0.0-44, which had to relax the NOT NULL this line would otherwise violate.
    attachment.setAttachmentRemoteId(null);
    attachment.setName(fileName);
    attachment.setMimeType(StringUtils.defaultIfBlank(mimeType, DEFAULT_ATTACHMENT_MIME_TYPE));
    attachment.setFileId(fileId);
    attachment.setFileSize((long) bytes.length);
    attachment = emailAttachmentDAO.save(attachment);
    touchDraft(userId, draftLocalId);
    return fromEmailAttachmentEntity(attachment);
  }

  /**
   * Takes an attachment that was only ever a MIME part path pointing INTO the draft's
   * copy on the mail server, and gives it bytes of its own in the platform's file
   * store — after which it is indistinguishable from a file the user attached here.
   * <p>
   * This is what a draft written on the user's phone needs before it can be edited.
   * Such a draft's attachments are addresses, not content: they name part "2" of one
   * particular message in the Drafts folder, and every push replaces that message and
   * deletes the old one. Rebuilding the message from a row that only knows an address
   * would put a copy up there without the file and then delete the copy that held it.
   * Once the bytes are on this side, everything downstream — the size cap, the upload
   * gate, the send gate, the part builder, the orphan bookkeeping — is the code that
   * already exists for a locally attached file, with no second notion of an attachment
   * anywhere.
   * <p>
   * <b>The part path is cleared</b>, and that is deliberate rather than tidying. It
   * addressed a part of a message that the very next push destroys, and a positional
   * path re-read against the REPLACEMENT message resolves to whatever happens to sit at
   * that index — which is the failure mode changeset 1.0.0-43's commit is entirely
   * about: an address that still looks valid and names something else. A row with no
   * path names nothing, which is honest; a row with a stale one names the wrong thing.
   * <p>
   * <b>The draft's own row is deliberately NOT touched</b> — no {@link #touchDraft},
   * no stepped revision, no state change. Bringing bytes over is bookkeeping about
   * where the content already is, not a change to what the draft says, and the same
   * argument {@link #markDraftUploaded} makes applies: routed through the edit path it
   * would look like a save and make the composer's next autosave arrive stale.
   * <p>
   * Idempotent: an attachment that already has a file is answered as it stands, without
   * writing a second copy of the same bytes. A materialization that fails half way
   * through a draft therefore costs only the parts it did not reach.
   * <p>
   * The answer is mapped from the LOADED instance and not from what {@code save} hands
   * back, for the reason {@link #saveDraftRow} sets out at length: nothing here is
   * {@code @Transactional}, so this row is detached and {@code save} on it is a MERGE
   * returning a different instance whose {@code email} is an uninitialised proxy over a
   * session that closes as it returns — and reading the folder and UID off it is the
   * first thing the mapper does.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param attachmentId the attachment row id
   * @param bytes the part's content, read from the server copy
   * @return the attachment as it now stands, or null when there is no such attachment,
   *         when no bytes were offered, or when the file store wrote nothing
   */
  public EmailAttachment materializeDraftAttachment(String userId, String draftLocalId, long attachmentId, byte[] bytes) {
    EmailAttachmentEntity attachment = emailAttachmentDAO.findByIdAndDraftLocalIdAndUserId(attachmentId, draftLocalId, userId)
                                                         .orElse(null);
    if (attachment == null) {
      return null;
    }
    if (attachment.getFileId() != null) {
      return fromEmailAttachmentEntity(attachment);
    }
    if (bytes == null) {
      return null;
    }
    String name = StringUtils.defaultIfBlank(attachment.getName(), DEFAULT_ATTACHMENT_NAME);
    Long fileId = saveAttachmentFileItem(bytes, name, attachment.getMimeType());
    if (fileId == null) {
      return null;
    }
    attachment.setFileId(fileId);
    attachment.setFileSize((long) bytes.length);
    // See above: the address it used to carry points into a message the next push
    // destroys, and a positional path resolved against the replacement names whatever
    // sits at that index.
    attachment.setAttachmentRemoteId(null);
    emailAttachmentDAO.save(attachment);
    return fromEmailAttachmentEntity(attachment);
  }

  /**
   * Removes one file from a draft: the row goes, and the file it pointed at is
   * recorded as unreferenced.
   * <p>
   * Recorded rather than deleted, deliberately, and it is the same rule the bulk
   * delete follows — one mechanism frees files, and it is the sweep. Deleting here
   * as well would be a second path with its own ordering to get right, for bytes that
   * are not urgent. The cost is that the bytes outlive the row until the sweep ships;
   * the marker is the record that they do.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param attachmentId the attachment row id
   * @return true when an attachment of that draft was found and removed
   */
  public boolean removeDraftAttachment(String userId, String draftLocalId, long attachmentId) {
    EmailAttachmentEntity attachment = emailAttachmentDAO.findByIdAndDraftLocalIdAndUserId(attachmentId, draftLocalId, userId)
                                                         .orElse(null);
    if (attachment == null) {
      return false;
    }
    Long fileId = attachment.getFileId();
    emailAttachmentDAO.delete(attachment);
    if (fileId != null) {
      recordOrphanFiles(List.of(fileId), userId);
    }
    touchDraft(userId, draftLocalId);
    return true;
  }

  /**
   * One attachment of one draft, addressed by its row id — what a download and a
   * detach both resolve first.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param attachmentId the attachment row id
   * @return the attachment without its bytes, or null when there is no such one
   */
  public EmailAttachment getDraftAttachment(String userId, String draftLocalId, long attachmentId) {
    return fromEmailAttachmentEntity(emailAttachmentDAO.findByIdAndDraftLocalIdAndUserId(attachmentId, draftLocalId, userId)
                                                       .orElse(null));
  }

  /**
   * Every attachment of one draft, oldest first — what the send path reads to put the
   * files back onto the message.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @return the attachments, oldest first, never null
   */
  public List<EmailAttachment> getDraftAttachments(String userId, String draftLocalId) {
    if (StringUtils.isBlank(draftLocalId)) {
      return List.of();
    }
    return emailAttachmentDAO.findByDraftLocalIdAndUserId(draftLocalId, userId)
                             .stream()
                             .map(this::fromEmailAttachmentEntity)
                             .filter(Objects::nonNull)
                             .toList();
  }

  /**
   * Marks a draft as edited: a stepped revision, a fresh edit time, and a state that
   * will make the next push re-upload it.
   * <p>
   * This is what makes attaching and detaching count as changes. A draft that is
   * already {@link DraftState#SYNCED} skips its next upload when nothing moved, so
   * without this a synced draft would accept a file and never send it — which the
   * design plan named as the most likely bug in the feature, and it is: everything
   * on screen looks right.
   * <p>
   * The revision is stepped from the ROW rather than from anything the client sent,
   * because the client did not send one — attaching is not an autosave and carries no
   * composed state. Stepping it here is also what makes the composer's next autosave,
   * which will carry the revision it believed in, land on the correct side of the
   * revision guard: it arrives stale, is dropped, and the composer picks the row's
   * revision back up out of the answer.
   * <p>
   * {@link DraftState#LOCAL_ONLY} is preserved rather than overwritten with DIRTY,
   * the same rule {@code buildNextDraftRevision} follows: LOCAL_ONLY means "no copy
   * has ever been up there", which stays true, and it is what the composer reads to
   * tell the user their words live only here.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   */
  private void touchDraft(String userId, String draftLocalId) {
    List<EmailBoxEntity> existing = emailBoxDao.findByUserIdAndDraftLocalIdWithAttachments(userId, draftLocalId, MailFolder.DRAFTS);
    if (existing.isEmpty()) {
      return;
    }
    EmailBoxEntity entity = existing.get(0);
    Date now = new Date();
    entity.setDraftRevision(entity.getDraftRevision() == null ? 1L : entity.getDraftRevision() + 1);
    entity.setDraftUpdatedDate(now);
    // Recency, which is what this column means, and attaching a file is activity: the
    // Drafts listing and the conversation list are both newest-first, and the sync
    // cleanup trims the oldest end of the cache.
    entity.setReceivedDate(now);
    entity.setDraftState(DraftState.LOCAL_ONLY.equals(entity.getDraftState()) ? DraftState.LOCAL_ONLY : DraftState.DIRTY);
    emailBoxDao.save(entity);
  }

  /**
   * Writes attachment bytes into the add-on's file namespace — the same shape the
   * contact photo and the connector illustration use, and deliberately the same
   * namespace ({@link EmailConnectorStorage#NAME_SPACE}).
   * <p>
   * That the namespace is SHARED with those two is worth stating where the writing
   * happens, because it forbids a whole family of cleanups: nothing may ever sweep
   * this namespace by "which files the mail tables do not reference", since the other
   * two owners' files do not appear there and would all be deleted. A file is freed
   * because something recorded it as unreferenced, never because a scan failed to
   * find it.
   * <p>
   * Always a fresh file, never an update in place: an attachment is not replaced, it
   * is removed and another is attached.
   *
   * @param bytes the file content
   * @param name the file name to store it under
   * @param mimeType its content type
   * @return the stored file id, or null when the file service wrote nothing
   */
  public Long saveAttachmentFileItem(byte[] bytes, String name, String mimeType) {
    try {
      FileItem fileItem = new FileItem(null,
                                       name,
                                       StringUtils.defaultIfBlank(mimeType, DEFAULT_ATTACHMENT_MIME_TYPE),
                                       EmailConnectorStorage.NAME_SPACE,
                                       bytes.length,
                                       new Date(),
                                       null,
                                       false,
                                       new ByteArrayInputStream(bytes));
      FileItem stored = fileService.writeFile(fileItem);
      return stored == null || stored.getFileInfo() == null ? null : stored.getFileInfo().getId();
    } catch (Exception e) {
      // A file that cannot be stored costs a file, not the draft the user is writing.
      LOG.warn("A draft attachment could not be written to the file store", e);
      return null;
    }
  }

  /**
   * Reads a stored draft attachment back, bytes and content type together — the REST
   * layer needs both to answer with an honest header.
   *
   * @param fileId the file id
   * @return the file item, or null when nothing is stored under that id
   */
  public FileItem getAttachmentFileItem(Long fileId) {
    if (fileId == null || fileId <= 0) {
      return null;
    }
    try {
      FileItem fileItem = fileService.getFile(fileId);
      return fileItem == null || fileItem.getAsByte() == null ? null : fileItem;
    } catch (Exception e) {
      LOG.warn("The stored draft attachment {} could not be read", fileId, e);
      return null;
    }
  }

  /**
   * Whether the file behind a stored attachment is still there — the cheap question,
   * asked before a draft is assembled into a message.
   * <p>
   * Metadata only, and deliberately: {@link #getAttachmentFileItem} reads the whole
   * file into memory, and asking "can this 20 MB file be read" by reading 20 MB is a
   * poor way to answer a question whose real subject is whether a row outlived its
   * file. What is checked is what can go wrong here — the file was freed while the
   * attachment row still names it — and a file whose metadata is present but whose
   * bytes are not fails one layer down, where the part is written.
   * <p>
   * A deleted file counts as gone. The file service keeps the row and flips a flag
   * rather than removing it, so "there is a FileInfo" is not the same question as
   * "there is a file".
   *
   * @param fileId the file id an attachment row carries
   * @return true when a live file sits behind it
   */
  public boolean attachmentFileExists(Long fileId) {
    if (fileId == null || fileId <= 0) {
      return false;
    }
    try {
      FileInfo fileInfo = fileService.getFileInfo(fileId);
      return fileInfo != null && !fileInfo.isDeleted();
    } catch (Exception e) {
      LOG.warn("The stored draft attachment {} could not be looked up", fileId, e);
      return false;
    }
  }

  /**
   * Records files as no longer referenced by anything, so that a later sweep can free
   * them.
   * <p>
   * Already-recorded ids are read and skipped rather than left to the unique index to
   * reject: this runs on a delete path, and a constraint violation would abort the
   * surrounding statement rather than the one row — losing an entire cleanup because
   * one file had already been recorded by an overlapping one is the wrong trade for a
   * race that is entirely ordinary here.
   *
   * @param fileIds the files to record; nulls and duplicates are tolerated
   * @param userId the owner the files hung off, for scoping and attribution
   */
  public void recordOrphanFiles(List<Long> fileIds, String userId) {
    if (fileIds == null || fileIds.isEmpty()) {
      return;
    }
    Set<Long> candidates = new HashSet<>(fileIds);
    candidates.remove(null);
    if (candidates.isEmpty()) {
      return;
    }
    candidates.removeAll(new HashSet<>(emailOrphanFileDAO.findRecordedFileIds(new ArrayList<>(candidates))));
    if (candidates.isEmpty()) {
      return;
    }
    Date now = new Date();
    emailOrphanFileDAO.saveAll(candidates.stream()
                                         .map(fileId -> new EmailOrphanFileEntity(null, fileId, userId, now))
                                         .toList());
  }

  /**
   * Whether a folder's cache already holds a message under a given Message-ID —
   * the identity test behind the stray-draft janitor, which removes a Drafts entry
   * whose Message-ID is already in Sent.
   * <p>
   * Message-ID equality and nothing else. It is the only cross-folder identity a
   * message actually has, and it is exact: subject, recipients or date would each
   * be a guess about two different messages being "the same one", which is the kind
   * of guess that deletes somebody's unsent words.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID to look for
   * @param folder the folder discriminator to look in
   * @return true when the folder's cache holds a message under that Message-ID
   */
  public boolean isMessageCachedInFolder(String userId, String mailHeaderId, String folder) {
    if (StringUtils.isBlank(mailHeaderId)) {
      return false;
    }
    return emailBoxDao.countByMailHeaderIdAndUserIdAndFolder(mailHeaderId, userId, folder) > 0;
  }

  /**
   * The ids of a folder's cached rows carrying a given Message-ID -- what the undo of
   * a move drops from the folder it takes the message back out of, should that folder
   * have been checked between the move and the undo and already hold a row for it.
   * Ids only, for the reason {@link #isMessageCachedInFolder} answers with a count:
   * the caller deletes them, and a body CLOB has no business being loaded on its way
   * out.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID to look for
   * @param folder the folder discriminator to look in
   * @return the matching row ids, empty for a blank Message-ID
   */
  public List<Long> getEmailIdsByMailHeaderId(String userId, String mailHeaderId, String folder) {
    if (StringUtils.isBlank(mailHeaderId)) {
      return List.of();
    }
    return emailBoxDao.findIdsByMailHeaderIdAndUserIdAndFolder(mailHeaderId, userId, folder);
  }

  /**
   * The UIDs of a folder's cached rows carrying a given Message-ID -- what the undo of a
   * move reads to find a message at its UID. UIDs only: no row is loaded.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID to look for
   * @param folder the folder discriminator to look in
   * @return the UIDs, empty for a blank Message-ID
   */
  public List<Long> getUidsByMailHeaderId(String userId, String mailHeaderId, String folder) {
    if (StringUtils.isBlank(mailHeaderId)) {
      return List.of();
    }
    return emailBoxDao.findUidsByMailHeaderIdAndUserIdAndFolder(mailHeaderId, userId, folder);
  }

  public void updateEmailReadStatusByMailRemoteIds(List<Long> mailRemoteIds, String userId, boolean readStatus, String folder) {
    emailBoxDao.updateReadStatusByMailRemoteIds(mailRemoteIds, userId, readStatus, folder);
  }

  /**
   * Claims the answer to a message's read-receipt request, on every cached copy of it:
   * nothing is claimed when any copy was already answered. The at-most-once guard of
   * the read receipt -- the caller sends only when this returned true.
   *
   * @param userId the mailbox owner
   * @param email the message, by its Message-ID, or by its id when it has none
   * @param state the answer
   * @return true when this call claimed the answer
   */
  public boolean claimReadReceipt(String userId, Email email, ReadReceiptState state) {
    if (StringUtils.isBlank(email.getMailHeaderId())) {
      return emailBoxDao.claimReadReceiptById(userId, email.getId(), state) > 0;
    }
    if (emailBoxDao.countAnsweredReadReceiptsByMailHeaderId(userId, email.getMailHeaderId()) > 0) {
      return false;
    }
    return emailBoxDao.claimReadReceiptByMailHeaderId(userId, email.getMailHeaderId(), state) > 0;
  }

  /**
   * Gives back a claim taken by {@link #claimReadReceipt}, on the copies that still
   * carry it, when the receipt it was taken for could not leave at all.
   *
   * @param userId the mailbox owner
   * @param email the message
   * @param state the claim to give back
   */
  public void releaseReadReceipt(String userId, Email email, ReadReceiptState state) {
    if (StringUtils.isBlank(email.getMailHeaderId())) {
      emailBoxDao.releaseReadReceiptById(userId, email.getId(), state);
    } else {
      emailBoxDao.releaseReadReceiptByMailHeaderId(userId, email.getMailHeaderId(), state);
    }
  }

  /**
   * Records as answered the pending read-receipt requests among the given messages of
   * one folder, whose server copies carry {@code $MDNSent} -- and on every other cached
   * copy of the same messages, by Message-ID, since one message has one answer. Two
   * statements at most, however many messages.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   * @param mailRemoteIds the UIDs carrying the keyword
   * @param mailHeaderIds their Message-IDs, those they have
   */
  public void markReadReceiptsAnswered(String userId, String folder, List<Long> mailRemoteIds, List<String> mailHeaderIds) {
    if (mailRemoteIds != null && !mailRemoteIds.isEmpty()) {
      emailBoxDao.markReadReceiptsAnswered(userId, folder, mailRemoteIds, ReadReceiptState.SENT);
    }
    if (mailHeaderIds != null && !mailHeaderIds.isEmpty()) {
      emailBoxDao.markReadReceiptsAnsweredByMailHeaderIds(userId, mailHeaderIds, ReadReceiptState.SENT);
    }
  }

  /**
   * Sets or clears the starred flag of all the given messages in one statement —
   * the starred twin of {@link #updateEmailReadStatusByMailRemoteIds}, and bulk for
   * the same reason: the sync reconcile applies its whole starred diff through one
   * call per direction, never one statement per message.
   *
   * @param mailRemoteIds the IMAP UIDs to update
   * @param userId the mailbox owner
   * @param starred the target starred value
   * @param folder the folder discriminator scoping the UIDs
   */
  public void updateEmailStarredStatusByMailRemoteIds(List<Long> mailRemoteIds, String userId, boolean starred, String folder) {
    if (mailRemoteIds != null && !mailRemoteIds.isEmpty()) {
      emailBoxDao.updateStarredStatusByMailRemoteIds(mailRemoteIds, userId, starred, folder);
    }
  }

  /**
   * The {@code References} header of a cached message, looked up by its Message-ID, so
   * a reply can extend the parent's chain rather than replace it. Null when the parent
   * is no longer cached (its window slot was reclaimed).
   */
  public String getMailReferencesByMailHeaderId(String mailHeaderId, String userId) {
    List<EmailBoxEntity> entities = emailBoxDao.findByMailHeaderIdAndUserId(mailHeaderId, userId);
    return entities.isEmpty() ? null : entities.get(0).getMailReferences();
  }

  /**
   * The distinct thread ids of the cached messages a new message points back to (by
   * Message-ID). Empty when it references nothing cached — i.e. it starts a new thread.
   */
  public List<String> getSiblingThreadIds(String userId, List<String> mailHeaderIds) {
    if (mailHeaderIds == null || mailHeaderIds.isEmpty()) {
      return List.of();
    }
    return emailBoxDao.findDistinctThreadIdsByMailHeaderIds(userId, mailHeaderIds);
  }

  /**
   * The distinct thread ids of already-cached messages that point back AT the given
   * message — its Message-ID appears in their {@code References} / {@code In-Reply-To}
   * — the reverse of {@link #getSiblingThreadIds}. Without this direction a reply
   * cached before its parent is invisible to the parent, and the conversation
   * silently splits in two; with both directions, thread grouping no longer depends
   * on the order messages are cached in.
   * <p>
   * The matching runs HERE, in Java, over the chains the DAO returns — not as a SQL
   * substring function. The References column is CLOB on some dialects (HSQLDB),
   * where {@code LOCATE} throws {@code SQLFeatureNotSupportedException}; the first
   * live reset with a SQL-side match aborted the sync and cached nothing. Matching in
   * Java is dialect-proof, and cheap: the candidate set is bounded by the per-user
   * cache cap, hundreds of short strings against a sync budget that is pure IMAP
   * latency. The id is normalized to its angle-bracketed RFC 5322 form before
   * matching, because the brackets are what makes the containment check token-exact:
   * {@code <a@host>} matches neither {@code <xa@host>} nor {@code <a@host.com>},
   * while a bare {@code a@host} would match both.
   *
   * @param userId the mailbox owner
   * @param messageId the message's own Message-ID, with or without angle brackets
   * @return the distinct thread ids of the cached messages referencing it, never null
   */
  public List<String> getThreadIdsReferencingMessageId(String userId, String messageId) {
    if (StringUtils.isBlank(messageId)) {
      return List.of();
    }
    String bracketedId = messageId.startsWith("<") && messageId.endsWith(">") ? messageId : "<" + messageId + ">";
    return emailBoxDao.findThreadReferenceChainsByUserId(userId)
                      .stream()
                      .filter(chain -> chainContains((String) chain[1], bracketedId)
                          || chainContains((String) chain[2], bracketedId))
                      .map(chain -> (String) chain[0])
                      .distinct()
                      .toList();
  }

  /**
   * Whether a raw {@code References} / {@code In-Reply-To} header value contains the
   * given angle-bracketed Message-ID. A plain containment check is exact here: ids
   * cannot contain {@code <} or {@code >} internally, so the brackets delimit the
   * token on both sides.
   *
   * @param chain the raw header value, may be null
   * @param bracketedId the angle-bracketed Message-ID to look for
   * @return true when the chain references the id
   */
  private boolean chainContains(String chain, String bracketedId) {
    return chain != null && chain.contains(bracketedId);
  }

  /**
   * The distinct thread ids of cached messages sharing an Exchange Thread-Index
   * conversation root — the same conversation even when References is broken.
   */
  public List<String> getThreadIdsByThreadIndexRoot(String userId, String threadIndexRoot) {
    if (threadIndexRoot == null || threadIndexRoot.isEmpty()) {
      return List.of();
    }
    return emailBoxDao.findDistinctThreadIdsByThreadIndexRoot(userId, threadIndexRoot);
  }

  /**
   * Of several thread ids, the one whose earliest message is oldest — the canonical id
   * a merge collapses the others into.
   */
  public String getOldestThreadId(String userId, List<String> threadIds) {
    if (threadIds == null || threadIds.isEmpty()) {
      return null;
    }
    List<String> ordered = emailBoxDao.findThreadIdsOrderedByAge(userId, threadIds);
    return ordered.isEmpty() ? null : ordered.get(0);
  }

  /**
   * Of the given IMAP UIDs, the ones already cached in a folder of the user's, each with
   * its row's local id (EXO-90555): what a search hit is decorated with -- "openable
   * locally", and the email_id the agent tools name a mail by. One IN statement for the
   * whole result list.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   * @param mailRemoteIds the candidate IMAP UIDs
   * @return the cached ones' local ids by UID, empty when none
   */
  public Map<Long, Long> getCachedEmailIds(String userId, String folder, List<Long> mailRemoteIds) {
    if (mailRemoteIds == null || mailRemoteIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, Long> ids = new HashMap<>();
    for (Object[] row : emailBoxDao.findCachedIdsByMailRemoteIds(userId, folder, mailRemoteIds)) {
      // One row per UID in a folder; were there two, the first stands -- either names a
      // copy of that very message, never another one.
      ids.putIfAbsent((Long) row[0], (Long) row[1]);
    }
    return ids;
  }

  /**
   * Every message eXo holds in a folder of the user's with its IMAP UID, each with its
   * row's local id (EXO-90888): what a search of the mail server narrowed to categories
   * starts from, the categories being eXo's links on these rows. One projection read.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the folder's cached local ids by UID, empty when none
   */
  public Map<Long, Long> getCachedFolderEmailIds(String userId, String folder) {
    Map<Long, Long> ids = new HashMap<>();
    for (Object[] row : emailBoxDao.findCachedIdsByUserIdAndFolder(userId, folder)) {
      // As in getCachedEmailIds: were a UID cached twice, either row names that message.
      ids.putIfAbsent((Long) row[0], (Long) row[1]);
    }
    return ids;
  }

  /**
   * Of some cached messages, the ones eXo filed under at least one of some categories
   * (EXO-90888): what a search narrowed to categories keeps. The links are read in
   * batches of {@link #CATEGORY_LOOKUP_SLICE} ids, one lookup each, as
   * {@link #getUnreadInboxCategoryIds} reads them -- never one lookup per message.
   *
   * @param emailIds the messages' local ids
   * @param categoryIds the categories, each already expanded to its subcategories
   * @return the ids of the messages linked to one of them, empty when none
   */
  public Set<Long> getEmailIdsInCategories(Collection<Long> emailIds, Set<Long> categoryIds) {
    if (emailIds == null || emailIds.isEmpty() || categoryIds == null || categoryIds.isEmpty()) {
      return Set.of();
    }
    List<Long> ids = List.copyOf(new LinkedHashSet<>(emailIds));
    Set<Long> inCategories = new HashSet<>();
    for (int from = 0; from < ids.size(); from += CATEGORY_LOOKUP_SLICE) {
      List<Long> slice = ids.subList(from, Math.min(from + CATEGORY_LOOKUP_SLICE, ids.size()));
      Map<String, List<Long>> linked = categoryLinkService.getLinkedIds(EmailCategoryPlugin.OBJECT_TYPE,
                                                                        slice.stream().map(String::valueOf).toList());
      if (linked == null) {
        continue;
      }
      slice.stream()
           .filter(id -> linked.getOrDefault(String.valueOf(id), List.of()).stream().anyMatch(categoryIds::contains))
           .forEach(inCategories::add);
    }
    return inCategories;
  }

  /**
   * Collapses several conversations into one: every row of {@code threadIds} is
   * rewritten onto {@code canonicalThreadId}, and the summaries written about the ids
   * that disappear go with them.
   * <p>
   * Dropping those summaries here rather than leaving them is not tidiness, and it is
   * why this method has a body worth reading at all. A merge happens when later mail
   * reveals that two conversations were always one — so a summary written under a
   * merged-away id describes a FRAGMENT of what is now a single conversation, and the
   * id it is filed under names nothing any reader will ever ask for. Left in place it
   * would be dead weight at best; if the merge later ran the other way (the canonical
   * id is whichever thread is oldest, which the arrival of an older message can
   * change), it would come back to life as a partial summary of a conversation that
   * had since absorbed everything the other one held.
   * <p>
   * The canonical id's own summary is deliberately kept and deliberately NOT dropped:
   * it is out of date, which is precisely what the staleness check is for — the merge
   * gives its conversation more messages than were counted, so the next read of it
   * answers stale on its own, without this method having to know anything about how
   * that is decided.
   *
   * @param userId the mailbox owner
   * @param canonicalThreadId the id the others are collapsed into
   * @param threadIds the conversation ids that disappear
   */
  public void mergeThreads(String userId, String canonicalThreadId, List<String> threadIds) {
    if (threadIds != null && !threadIds.isEmpty()) {
      emailBoxDao.mergeThreads(userId, canonicalThreadId, threadIds);
      List<String> mergedAwayIds = threadIds.stream().filter(threadId -> !StringUtils.equals(threadId, canonicalThreadId)).toList();
      if (!mergedAwayIds.isEmpty()) {
        emailThreadAiSummaryDAO.deleteByUserIdAndThreadIds(userId, mergedAwayIds);
      }
    }
  }

  /**
   * The stored summary of a conversation, exactly as it was written down.
   * <p>
   * Deliberately the raw row and not a verdict on it: whether it still describes the
   * conversation is a business question, decided one layer up against
   * {@link #getThreadFingerprint}, and this layer settles nothing.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return the stored summary, or null when none has been written
   */
  public EmailThreadAiSummaryEntity getThreadAiSummary(String userId, String threadId) {
    List<EmailThreadAiSummaryEntity> summaries = emailThreadAiSummaryDAO.findByUserIdAndThreadId(userId, threadId);
    return summaries.isEmpty() ? null : summaries.get(0);
  }

  /**
   * Writes a conversation's summary, replacing whatever was there.
   * <p>
   * It updates the existing row rather than inserting a second one, because the pair
   * (owner, conversation) is unique in the database and a summary is a cache entry:
   * there is one current answer per conversation, and the previous one is of no
   * interest once a newer has been written. Keeping the row's id also means anything
   * that happens to hold one still resolves.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @param summary the written summary
   * @param fingerprint the conversation as it stood when it was written
   * @param agentNameId which producer wrote it
   * @return the stored row
   */
  public EmailThreadAiSummaryEntity saveThreadAiSummary(String userId,
                                                        String threadId,
                                                        String summary,
                                                        ThreadFingerprint fingerprint,
                                                        String agentNameId) {
    EmailThreadAiSummaryEntity entity = getThreadAiSummary(userId, threadId);
    if (entity == null) {
      entity = new EmailThreadAiSummaryEntity();
      entity.setUserId(userId);
      entity.setThreadId(threadId);
    }
    entity.setSummary(summary);
    entity.setMessageCount(fingerprint == null ? null : fingerprint.messageCount());
    entity.setNewestMessageKey(fingerprint == null ? null : fingerprint.newestMessageKey());
    entity.setAgentNameId(agentNameId);
    entity.setCreatedDate(new Date());
    return emailThreadAiSummaryDAO.save(entity);
  }

  /**
   * Drops every summary of a mailbox — for the paths that throw the mail itself away.
   *
   * @param userId the mailbox owner
   */
  public void deleteThreadAiSummaries(String userId) {
    emailThreadAiSummaryDAO.deleteByUserId(userId);
  }

  /**
   * Where a conversation's real mail sits: its cached messages, grouped by the folder
   * each row is cached in, as the IMAP UIDs that folder numbers them by.
   * <p>
   * Read off the same projection as {@link #getThreadFingerprint} rather than off
   * {@link #getEmailsByThreadId}, for the same reason: this answers "which folders
   * must an action on this conversation reach", and dragging every body and every
   * attachment row through the persistence layer to list a few UIDs is the mistake
   * that projection was written to undo. And unlike the conversation reader's query,
   * this one hides no folder: an action on the whole conversation (EXO-89942) has to
   * see every copy, and it is the caller that decides which folders it may act on.
   * <p>
   * Drafts are not in the answer (the projection leaves them out): an unsent reply is
   * not mail to be filed away, and the caller's per-folder rules would refuse the
   * Drafts folder anyway.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return the conversation's UIDs by folder key, in the order the folders were met
   *         newest-message first; empty when the conversation holds no real mail
   */
  public Map<String, List<Long>> getConversationMessageIdsByFolder(String userId, String threadId) {
    Map<String, List<Long>> idsByFolder = new LinkedHashMap<>();
    for (Object[] row : emailBoxDao.findThreadFingerprintRows(userId, threadId)) {
      String folder = (String) row[0];
      Long mailRemoteId = (Long) row[1];
      if (folder == null || mailRemoteId == null) {
        continue;
      }
      idsByFolder.computeIfAbsent(folder, key -> new ArrayList<>()).add(mailRemoteId);
    }
    return idsByFolder;
  }

  /**
   * What a conversation's real mail looks like right now: its newest message's
   * identity and how many distinct messages it holds.
   * <p>
   * Read off a projection rather than off {@link #getEmailsByThreadId}, and that is
   * the difference between a cheap check and an expensive one: this runs on every read
   * of a stored summary, and the full read pulls every body, every attachment row and
   * every recipient string of the conversation to answer a question about a UID and a
   * number.
   * <p>
   * The count is DISTINCT by Message-ID, matching what the reader shows and what
   * {@code getThreadSummaries} counts. A message cached in two folders — the normal
   * case for a provider whose All Mail overlaps the inbox, and the guaranteed case
   * after thread completion — is one message. Counting rows instead would report every
   * completed conversation as having grown, which is the one thing the count is asked
   * about. Rows with no Message-ID at all (rare, but legitimate) fall back to their own
   * folder+UID, so they count once each rather than collapsing together.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return the conversation's fingerprint, never null; empty (null key, count 0) when
   *         the conversation holds no real mail
   */
  public ThreadFingerprint getThreadFingerprint(String userId, String threadId) {
    List<Object[]> rows = emailBoxDao.findThreadFingerprintRows(userId, threadId);
    if (rows.isEmpty()) {
      return new ThreadFingerprint(null, 0);
    }
    Set<String> distinctMessages = new HashSet<>();
    for (Object[] row : rows) {
      String mailHeaderId = (String) row[2];
      distinctMessages.add(StringUtils.isBlank(mailHeaderId) ? messageKey(row) : mailHeaderId);
    }
    return new ThreadFingerprint(messageKey(rows.get(0)), distinctMessages.size());
  }

  /**
   * A message's identity as the fingerprint stores it: its folder and its IMAP UID,
   * which together are the only thing that names one message and not another (UIDs are
   * per-folder, so the number alone is ambiguous).
   *
   * @param row a {@code [folder, mailRemoteId, mailHeaderId]} fingerprint row
   * @return the {@code FOLDER:UID} key
   */
  private String messageKey(Object[] row) {
    return StringUtils.defaultString((String) row[0], MailFolder.INBOX) + ":" + row[1];
  }

  public void updateThreadInfo(String userId, Long mailRemoteId, String threadId, String inReplyTo, String mailReferences, String folder, String threadIndexRoot) {
    emailBoxDao.updateThreadInfo(userId, mailRemoteId, threadId, inReplyTo, mailReferences, folder, threadIndexRoot);
  }

  public void updateThreadIndexRoot(String userId, Long mailRemoteId, String folder, String threadIndexRoot) {
    emailBoxDao.updateThreadIndexRoot(userId, mailRemoteId, folder, threadIndexRoot);
  }

  /**
   * Blanks the sender of one cached message whose server copy names no author, once: a
   * row already blank is not written.
   *
   * @param userId the mailbox owner
   * @param mailRemoteId the message's IMAP UID within its folder
   * @param folder the folder discriminator
   * @return true when the row's sender was set and is now blank
   */
  public boolean blankSender(String userId, Long mailRemoteId, String folder) {
    return emailBoxDao.blankSender(userId, mailRemoteId, folder) > 0;
  }

  public Email getEmailByMailRemoteIdAndUserId(long mailRemoteId,
                                               String userId,
                                               String userEmail,
                                               String folder,
                                               boolean withAttachments,
                                               boolean withRecipients,
                                               boolean withProfile) {
    EmailBoxEntity emailBoxEntity = emailBoxDao.findByMailRemoteIdAndUserIdAndFolder(mailRemoteId, userId, folder);
    return fromEntity(emailBoxEntity, withAttachments, false, userId, userEmail, withRecipients, withProfile);
  }

  public Email getEmailById(long id, String userId, String userEmail) {
    EmailBoxEntity emailBoxEntity = emailBoxDao.findById(id).orElse(null);
    return fromEntity(emailBoxEntity, true, false, userId, userEmail, true, true);
  }

  /**
   * Every cached message of a mailbox, every folder, TRASH included — the TOTAL
   * read, and the one a caller has to want on purpose.
   * <p>
   * Its only legitimate use is deleting a mailbox's data: the disconnect and rebind
   * cleanup, which must reach every row or leave deleted mail behind, outliving the
   * account it belonged to. Anything that puts mail in front of a user reads
   * {@link #getEmailsForSearch(String)} instead — see
   * {@link EmailBoxDAO#findByUserIdWithAttachments} for why the two are separate
   * queries rather than one with a flag.
   *
   * @param userId the mailbox owner
   * @return every one of the user's cached messages, newest first
   */
  public List<Email> getEmails(String userId) {
    List<EmailBoxEntity> emailBoxEntities = emailBoxDao.findByUserIdWithAttachments(userId);
    return toListing(emailBoxEntities, userId);
  }

  /**
   * The cached mailbox as the search over cached mail needs it: subject, sender, body,
   * dates and flags, and nothing else -- minus the mail the user deleted and the mail
   * the server quarantined.
   * <p>
   * Trash and Junk ({@link MailFolder#HIDDEN_FOLDERS}) are left out because search is
   * the read where a hidden message is hardest to recognise as one: a hit carries a
   * subject, a sender and a date, and nothing about it says it came out of the bin --
   * or that the server had already decided it was a phishing attempt.
   * <p>
   * Deliberately not {@link #getEmails(String)}. That one fetches every attachment, asks
   * the category service for the linked ids of every single message, and builds an HTML
   * excerpt per row — all of which the search discards. On the mailbox cache size this
   * add-on keeps (a thousand messages by default) that is a per-message round trip on a
   * read the platform's unified search fires on every search, for every user.
   *
   * @param userId the mailbox owner
   * @return the cached messages, newest first, carrying only what a search reads
   */
  public List<Email> getEmailsForSearch(String userId) {
    return getEmailsForSearch(userId, List.of());
  }

  /**
   * {@link #getEmailsForSearch(String)} leaving further folders out -- the mailboxes
   * somebody shared with the user, which the unified search does not offer in phase 1
   * (EXO-90557).
   *
   * @param userId the mailbox owner
   * @param alsoExcluded the folders to leave out beside the hidden ones
   * @return the showable cached messages, newest first
   */
  public List<Email> getEmailsForSearch(String userId, List<String> alsoExcluded) {
    List<String> excluded = new ArrayList<>(MailFolder.HIDDEN_FOLDERS);
    excluded.addAll(alsoExcluded == null ? List.of() : alsoExcluded);
    return emailBoxDao.findByUserIdForSearch(userId, excluded).stream().map(entity -> fromEntityForSearch(entity, false)).toList();
  }

  /**
   * The cached messages of some folders, as the search over cached mail needs them --
   * the folders of the mailboxes shared with the user that the unified search reads
   * (EXO-90554). One query for all of them.
   *
   * @param userId the user whose mirror it is
   * @param folders the folder keys to read; nothing is read when empty
   * @return their cached messages, newest first, carrying only what a search reads
   */
  public List<Email> getEmailsForSearchInFolders(String userId, Collection<String> folders) {
    return getEmailsForSearchInFolders(userId, folders, false);
  }

  /**
   * The same read, with the To and Cc recipients of each message when asked: the search
   * of a shared mailbox's copy needs them for its recipient criterion (EXO-90838), and
   * only then -- the unified search, which reads every row, never matches on them.
   *
   * @param userId the user whose mirror it is
   * @param folders the folder keys to read; nothing is read when empty
   * @param withRecipients whether to read the To and Cc recipients of each message
   * @return their cached messages, newest first, carrying only what a search reads
   */
  public List<Email> getEmailsForSearchInFolders(String userId, Collection<String> folders, boolean withRecipients) {
    if (folders == null || folders.isEmpty()) {
      return List.of();
    }
    return emailBoxDao.findByUserIdAndFoldersForSearch(userId, folders)
                      .stream()
                      .map(entity -> fromEntityForSearch(entity, withRecipients))
                      .toList();
  }

  /**
   * The ids of the cached messages of some folders that carry an attachment, for the
   * search of eXo's copy of a shared mailbox (EXO-90838). One query, ids only.
   *
   * @param userId the user whose copy it is
   * @param folders the folder keys to read; nothing is read when empty
   * @return the ids, never null
   */
  public Set<Long> getEmailIdsWithAttachmentsInFolders(String userId, Collection<String> folders) {
    if (folders == null || folders.isEmpty()) {
      return Set.of();
    }
    return new HashSet<>(emailAttachmentDAO.findEmailIdsWithAttachmentsByUserIdAndFolders(userId, folders));
  }

  /**
   * The ids of the cached messages of some folders that carry an attachment of one of
   * some kinds and whose name contains some text (EXO-90910): what a search asking for a
   * kind of attachment, or a file name, keeps. One query of three columns: the name is
   * matched by the database, literally and case ignored, and the kind here, by
   * {@link SearchAttachmentType#matches} on each row's name and MIME type. The rows read
   * are the folders' attachment rows, which the copy's own size bounds.
   *
   * @param userId the user whose copy it is
   * @param folders the folder keys to read; nothing is read when empty
   * @param types the kinds, one of which an attachment must be; none means any kind
   * @param nameFragment the text an attachment's name must contain, case ignored; blank
   *          means any name. Taken whole: the caller bounds it.
   * @return the ids of the messages with such an attachment, never null
   */
  public Set<Long> getEmailIdsWithMatchingAttachmentsInFolders(String userId,
                                                               Collection<String> folders,
                                                               Collection<SearchAttachmentType> types,
                                                               String nameFragment) {
    if (folders == null || folders.isEmpty()) {
      return Set.of();
    }
    String namePattern = toContainsPattern(nameFragment, Integer.MAX_VALUE);
    List<Object[]> rows = namePattern == null ? emailAttachmentDAO.findAttachmentsForSearchByUserIdAndFolders(userId, folders)
                                              : emailAttachmentDAO.findAttachmentsForSearchByUserIdAndFoldersAndName(userId,
                                                                                                                    folders,
                                                                                                                    namePattern);
    Set<Long> ids = new HashSet<>();
    for (Object[] row : rows) {
      if (types == null || types.isEmpty() || types.stream().anyMatch(type -> type.matches((String) row[1], (String) row[2]))) {
        ids.add((Long) row[0]);
      }
    }
    return ids;
  }

  /**
   * The owner's cached messages whose subject or sender (name or address) contains
   * a keyword, newest first, for the editors' "/mail" link picker.
   * <p>
   * One query on the mailbox cache, bounded in SQL, reading four columns: the
   * picker fires on every pause in the typing, so it never loads the mailbox, never
   * calls the IMAP server and never reads a row per result. Drafts, Trash and Junk
   * are never offered ({@link #LINK_EXCLUDED_FOLDERS}). The keyword is trimmed,
   * capped to {@link #MAX_LINK_KEYWORD_LENGTH} characters and matched literally:
   * a {@code %} or a {@code _} typed by the user is not a wildcard.
   *
   * @param userId the mailbox owner, whose rows only are read
   * @param keyword the searched text
   * @param offset how many matches to skip, negative read as 0
   * @param limit how many matches at most, capped to {@link #MAX_LINK_RESULTS}
   * @return light {@link Email}s carrying id, owner, subject, sender and date;
   *         empty for a blank owner, a blank keyword or a non-positive limit
   */
  public List<Email> searchEmailsForLink(String userId, String keyword, int offset, int limit) {
    String pattern = toContainsPattern(keyword);
    if (StringUtils.isBlank(userId) || pattern == null || limit <= 0) {
      return Collections.emptyList();
    }
    List<Object[]> rows = emailBoxDao.findLinkCandidatesByUserId(userId,
                                                                 LINK_EXCLUDED_FOLDERS,
                                                                 pattern,
                                                                 Math.max(0, offset),
                                                                 Math.min(limit, MAX_LINK_RESULTS));
    return rows.stream().map(row -> {
      Email email = new Email();
      email.setId((Long) row[0]);
      email.setUserId(userId);
      email.setSubject((String) row[1]);
      email.setSender(toLightSender((String) row[2]));
      email.setReceivedDate((Date) row[3]);
      return email;
    }).toList();
  }

  /**
   * The case-insensitive {@code LIKE} pattern matching a keyword anywhere, the
   * keyword taken literally.
   * <p>
   * The escape character ({@code !}) is escaped first, then {@code %} and
   * {@code _}, so that none of the three keeps a meaning in the pattern.
   *
   * @param keyword the searched text, untrusted
   * @return {@code %keyword%} lower-cased and escaped, or {@code null} for a blank
   *         keyword
   */
  public static String toContainsPattern(String keyword) {
    return toContainsPattern(keyword, MAX_LINK_KEYWORD_LENGTH);
  }

  /**
   * The case-insensitive {@code LIKE} pattern matching a text anywhere, the text taken
   * literally and cut to a length: {@link #toContainsPattern(String)} for any caller's
   * bound (EXO-90910).
   *
   * @param keyword the searched text, untrusted
   * @param maxLength how many characters of the trimmed text are kept
   * @return {@code %keyword%} lower-cased and escaped, or {@code null} for a blank
   *         keyword
   */
  public static String toContainsPattern(String keyword, int maxLength) {
    String text = StringUtils.trim(keyword);
    if (StringUtils.isEmpty(text)) {
      return null;
    }
    text = StringUtils.left(text, maxLength).toLowerCase(Locale.ROOT);
    String escaped = text.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
                         .replace("%", LIKE_ESCAPE + "%")
                         .replace("_", LIKE_ESCAPE + "_");
    return "%" + escaped + "%";
  }

  /**
   * Whether a mailbox holds mail sent from an address, in any folder (EXO-90891).
   *
   * @param userId the mailbox owner
   * @param address the sender's address
   * @return true when one of the owner's cached messages was sent from it
   */
  public boolean hasMailFrom(String userId, String address) {
    String key = StringUtils.trim(address);
    if (StringUtils.isBlank(userId) || StringUtils.isEmpty(key)) {
      return false;
    }
    key = key.toLowerCase(Locale.ROOT);
    String escaped = key.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
                        .replace("%", LIKE_ESCAPE + "%")
                        .replace("_", LIKE_ESCAPE + "_");
    return !emailBoxDao.findOneIdBySenderAddress(userId, "%," + escaped, key).isEmpty();
  }

  /**
   * Whether a mailbox holds mail sent from an address that passed DMARC for its domain
   * and failed no sender check, in any folder (EXO-90893): the condition for the mail
   * list to be offered that address's brand logo.
   *
   * @param userId the mailbox owner
   * @param address the sender's address
   * @return true when one of the owner's cached messages from it was vouched for
   */
  public boolean hasVerifiedMailFrom(String userId, String address) {
    String key = StringUtils.trim(address);
    if (StringUtils.isBlank(userId) || StringUtils.isEmpty(key)) {
      return false;
    }
    key = key.toLowerCase(Locale.ROOT);
    String escaped = key.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
                        .replace("%", LIKE_ESCAPE + "%")
                        .replace("_", LIKE_ESCAPE + "_");
    return !emailBoxDao.findOneVerifiedIdBySenderAddress(userId, "%," + escaped, key).isEmpty();
  }

  /**
   * The newest rows of a folder whose DMARC verdict was never recorded (EXO-90909), for
   * it to be filled in from the mail server's header: each with its id, folder,
   * Message-ID, UID and sender, nothing else.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @param limit how many at most
   * @return the rows, newest first
   */
  public List<Email> getEmailsWithoutDmarcVerdict(String userId, String folder, int limit) {
    if (StringUtils.isBlank(userId) || StringUtils.isBlank(folder) || limit <= 0) {
      return List.of();
    }
    return emailBoxDao.findWithoutDmarcVerdict(userId, folder, PageRequest.of(0, limit)).stream().map(row -> {
      Email email = new Email();
      email.setId((Long) row[0]);
      email.setFolder((String) row[1]);
      email.setMailHeaderId((String) row[2]);
      email.setMailRemoteId((Long) row[3]);
      String sender = (String) row[4];
      if (StringUtils.isNotBlank(sender)) {
        String[] parts = splitStoredPerson(sender);
        email.setSender(new EmailSender(parts[0], parts[1], null, null));
      }
      return email;
    }).toList();
  }

  /**
   * Records the DMARC verdict of rows of a mailbox that had none (EXO-90909); a row given
   * one meanwhile keeps its own.
   *
   * @param userId the mailbox owner
   * @param ids the rows
   * @param dmarcPass the verdict
   * @return how many rows were written
   */
  public int setDmarcVerdict(String userId, Collection<Long> ids, boolean dmarcPass) {
    if (StringUtils.isBlank(userId) || ids == null || ids.isEmpty()) {
      return 0;
    }
    return emailBoxDao.setDmarcVerdict(userId, ids, dmarcPass);
  }

  /**
   * Maps a cached row to what a search reads: its keys, subject, date, flags, raw body
   * and sender, and its To and Cc recipients when asked -- never its attachments.
   *
   * @param emailBoxEntity the row, may be null
   * @param withRecipients whether to parse the To and Cc recipients
   * @return the light message, or null for no row
   */
  @SneakyThrows
  private Email fromEntityForSearch(EmailBoxEntity emailBoxEntity, boolean withRecipients) {
    if (emailBoxEntity == null) {
      return null;
    }
    Email email = new Email();
    email.setId(emailBoxEntity.getId());
    email.setMailRemoteId(emailBoxEntity.getMailRemoteId());
    email.setUserId(emailBoxEntity.getUserId());
    email.setFolder(emailBoxEntity.getFolder());
    // Free: it is a column on the row already fetched, and it is how a search hit is
    // opened back in the conversation it belongs to.
    email.setMailHeaderId(emailBoxEntity.getMailHeaderId());
    email.setSubject(emailBoxEntity.getSubject());
    email.setReceivedDate(emailBoxEntity.getReceivedDate());
    email.setRead(emailBoxEntity.isRead());
    email.setStarred(emailBoxEntity.isStarred());
    // Who wrote it (EXO-91995), carried onto the hit: two columns of the same row.
    email.setMessageKind(emailBoxEntity.getMessageKind());
    email.setBouncedRecipients(EmailMessageKindUtils.splitRecipients(emailBoxEntity.getBouncedRecipients()));
    // The raw body: the caller matches on its text and cuts its own excerpt around the
    // hit, so reducing it to text here would only do the work twice.
    email.setContent(new EmailContent(emailBoxEntity.getBody()));
    if (withRecipients) {
      // The To and Cc recipients, for the recipient criterion of the search of a shared
      // mailbox's copy (EXO-90838): parsed from the row already read, with no profile.
      email.setTo(EmailConnectorUtils.getEmailRecipients(toRecipientsInternetAddresses(emailBoxEntity.getTo()),
                                                         emailBoxEntity.getUserId(),
                                                         false));
      email.setCc(EmailConnectorUtils.getEmailRecipients(toRecipientsInternetAddresses(emailBoxEntity.getCc()),
                                                         emailBoxEntity.getUserId(),
                                                         false));
    }
    // A row of a message with no From stores a blank sender, which a split on the comma
    // alone cannot read back.
    String[] emailSenderParts = splitStoredPerson(emailBoxEntity.getSender());
    email.setSender(EmailConnectorUtils.getEmailSender(new InternetAddress(emailSenderParts[1], emailSenderParts[0]), false));
    return email;
  }

  /**
   * The UIDs cached in one folder strictly between two bounds, highest first.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @param aboveUid the exclusive lower bound
   * @param belowUid the exclusive upper bound
   * @param limit how many at most
   * @return the UIDs, highest first, never null
   */
  public List<Long> getUidsBetween(String userId, String folder, long aboveUid, long belowUid, int limit) {
    if (limit <= 0 || belowUid <= aboveUid + 1) {
      return Collections.emptyList();
    }
    return emailBoxDao.findUidsBetween(userId, folder, aboveUid, belowUid, PageRequest.of(0, limit));
  }

  /**
   * The custom and shared-mailbox folder keys a user's cache holds mail under.
   *
   * @param userId the user
   * @return the distinct keys, never null
   */
  public List<String> getCustomFolderKeys(String userId) {
    return emailBoxDao.findCustomFolderKeysByUserId(userId);
  }

  /**
   * The highest UID cached in one folder.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the highest UID, 0 when the folder has no cached row
   */
  public long getMaxUid(String userId, String folder) {
    Long maxUid = emailBoxDao.findMaxUid(userId, folder);
    return maxUid == null ? 0L : maxUid;
  }

  public List<Email> getEmails(String userId, String folder) {
    List<EmailBoxEntity> emailBoxEntities = emailBoxDao.findByUserIdAndFolderWithAttachments(userId, folder);
    return toListing(emailBoxEntities, userId);
  }

  /**
   * The starred messages of a folder, for the list's starred filter. Filtered in SQL
   * (see the DAO) rather than over {@link #getEmails(String, String)}'s result, so a
   * mailbox with three starred messages does not load its whole cached folder, body
   * CLOBs included, to keep three rows.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the folder's starred messages, newest first
   */
  public List<Email> getStarredEmails(String userId, String folder) {
    List<EmailBoxEntity> emailBoxEntities = emailBoxDao.findStarredByUserIdAndFolderWithAttachments(userId, folder);
    return toListing(emailBoxEntities, userId);
  }

  /**
   * The user's starred messages outside the given folders, as light rows carrying
   * their id, folder, Message-ID and UID only: what the Favorites drawer is reconciled
   * from, and what a favorite's copies are unstarred through.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders left out
   * @return the starred rows, newest first
   */
  public List<Email> getStarredEmailKeys(String userId, List<String> excludedFolders) {
    return toStarredKeys(emailBoxDao.findStarredKeysByUserIdExcludingFolders(userId, excludedFolders));
  }

  /**
   * The user's starred copies of one message outside the given folders, as the same
   * light rows: what a favorite's removal unstars, read by the Message-ID the copies
   * share rather than from every starred row of the mailbox.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID the copies share
   * @param excludedFolders the folders left out
   * @return the starred copies, newest first
   */
  public List<Email> getStarredCopyKeys(String userId, String mailHeaderId, List<String> excludedFolders) {
    return toStarredKeys(emailBoxDao.findStarredKeysByUserIdAndMailHeaderIdExcludingFolders(userId, mailHeaderId, excludedFolders));
  }

  /**
   * The owner's cached copies of some messages, by their Message-IDs, outside the given
   * folders, as light rows: id, folder, Message-ID, UID, subject, sender, date, read and
   * starred, nothing else -- what the mailbox's "Suggestions" view lists (EXO-90851).
   * Drafts are never among them. One query, whatever the number of Message-IDs.
   *
   * @param userId the mailbox owner, whose rows only are read
   * @param mailHeaderIds the Message-IDs; nothing is read when there is none
   * @param excludedFolders the folders left out, not empty
   * @return every copy found, newest first
   */
  public List<Email> getListedEmailsByMailHeaderIds(String userId, Collection<String> mailHeaderIds, Collection<String> excludedFolders) {
    if (StringUtils.isBlank(userId) || mailHeaderIds == null || mailHeaderIds.isEmpty()) {
      return List.of();
    }
    return emailBoxDao.findListedByUserIdAndMailHeaderIds(userId, mailHeaderIds, excludedFolders)
                      .stream()
                      .map(EmailBoxStorage::toListedEmail)
                      .toList();
  }

  /**
   * A light listed row out of the projection {@code [id, folder, mailHeaderId,
   * mailRemoteId, subject, sender, receivedDate, read, starred, threadId]}, the sender
   * read through {@link #splitStoredPerson} as {@link #toLightSender} reads it: named by
   * its address when the column carries no name.
   *
   * @param row the projected row
   * @return the row as an email carrying those fields only
   */
  private static Email toListedEmail(Object[] row) {
    Email email = new Email();
    email.setId((Long) row[0]);
    email.setFolder((String) row[1]);
    email.setMailHeaderId((String) row[2]);
    email.setMailRemoteId((Long) row[3]);
    email.setSubject((String) row[4]);
    String sender = (String) row[5];
    if (StringUtils.isNotBlank(sender)) {
      String[] parts = splitStoredPerson(sender);
      email.setSender(new EmailSender(StringUtils.isBlank(parts[0]) ? parts[1] : parts[0], parts[1], null, null));
    }
    email.setReceivedDate((Date) row[6]);
    email.setRead(Boolean.TRUE.equals(row[7]));
    email.setStarred(Boolean.TRUE.equals(row[8]));
    email.setThreadId((String) row[9]);
    return email;
  }

  /**
   * Light starred rows out of the key projection {@code [id, folder, mailHeaderId, mailRemoteId]}.
   *
   * @param rows the projected rows
   * @return the rows as starred emails carrying those four fields only
   */
  private static List<Email> toStarredKeys(List<Object[]> rows) {
    return rows.stream().map(row -> {
      Email email = new Email();
      email.setId((Long) row[0]);
      email.setFolder((String) row[1]);
      email.setMailHeaderId((String) row[2]);
      email.setMailRemoteId((Long) row[3]);
      email.setStarred(true);
      return email;
    }).toList();
  }

  /**
   * What the list needs to know about each of the user's conversations that the
   * folder it is listing cannot tell it: the full cross-folder message count
   * (Gmail-style, rather than only the messages that happen to be in the folder on
   * screen), whether the conversation carries a draft, and — where it does — who the
   * conversation is with.
   * <p>
   * Keyed by thread id so the caller decorates a page of rows by lookup instead of
   * by a query per row. Two statements for the whole listing, not one, and the split
   * is about cost rather than tidiness: the count is
   * {@code COUNT(DISTINCT Message-ID)} over the conversation's rows, and adding the
   * sender to that {@code GROUP BY} would break it. A sent draft is cached twice for
   * a while — the DRAFTS row and the SENT copy that went out under the very
   * Message-ID it minted — and the two rows carry the sender written by two
   * different code paths, so grouping by sender would count them as two messages and
   * the number beside the participants would jump as the user pressed Send, which is
   * the exact behaviour {@link EmailBoxDAO#summarizeThreadsByUserId} was shaped to
   * avoid. The second statement is scoped to draft-carrying conversations and
   * normally answers nothing at all.
   *
   * @param userId the mailbox owner
   * @param userEmail the owner's own address, kept OUT of the participant names —
   *          Gmail's convention is "me", never your own display name, and a draft's
   *          sender is always the owner
   * @return a map of thread id to its summary, never null
   */
  public Map<String, ThreadSummary> getThreadSummaries(String userId, String userEmail) {
    return getThreadSummaries(userId, userEmail, List.of());
  }

  /**
   * {@link #getThreadSummaries(String, String)} leaving further folders out -- the
   * user's own list does not count the copies a mailbox shared with them holds of the
   * same conversation (EXO-90557).
   *
   * @param userId the mailbox owner
   * @param userEmail the owner's own address
   * @param alsoExcluded the folders to leave out beside the hidden ones
   * @return the summaries, by thread id
   */
  public Map<String, ThreadSummary> getThreadSummaries(String userId, String userEmail, List<String> alsoExcluded) {
    List<String> excluded = new ArrayList<>(MailFolder.HIDDEN_FOLDERS);
    excluded.addAll(alsoExcluded == null ? List.of() : alsoExcluded);
    return summarize(emailBoxDao.summarizeThreadsByUserId(userId, excluded), getDraftThreadParticipants(userId, userEmail));
  }

  /**
   * The conversations of a mailbox somebody shared with the user, counted within its
   * folders alone (EXO-90557): none of the user's own copies or drafts, so no row there
   * reads "Draft" or counts a reply the user keeps in their own Sent.
   *
   * @param userId the delegate whose mirror it is
   * @param folders the shared mailbox's folder keys
   * @return the summaries, by thread id
   */
  public Map<String, ThreadSummary> getMailboxThreadSummaries(String userId, List<String> folders) {
    if (folders == null || folders.isEmpty()) {
      return new HashMap<>();
    }
    return summarize(emailBoxDao.summarizeThreadsByUserIdInFolders(userId, folders), Map.of());
  }

  /**
   * {@link #getThreadSummaries(String, String, List)} over some conversations only, and
   * without the draft's participants, which only a draft row reads: what a list of
   * search hits or of the "Suggestions" view counts its mails' conversations by
   * (EXO-90882). One query, whatever the number of conversations.
   *
   * @param userId the mailbox owner
   * @param threadIds the conversations; nothing is read when there is none
   * @param alsoExcluded the folders to leave out beside the hidden ones
   * @return the summaries found, by thread id
   */
  public Map<String, ThreadSummary> getThreadSummariesOf(String userId, Collection<String> threadIds, List<String> alsoExcluded) {
    if (threadIds == null || threadIds.isEmpty()) {
      return new HashMap<>();
    }
    List<String> excluded = new ArrayList<>(MailFolder.HIDDEN_FOLDERS);
    excluded.addAll(alsoExcluded == null ? List.of() : alsoExcluded);
    return summarize(emailBoxDao.summarizeThreadsByUserIdAndThreadIds(userId, threadIds, excluded), Map.of());
  }

  /**
   * {@link #getMailboxThreadSummaries} over some conversations only, for the same lists
   * (EXO-90882).
   *
   * @param userId the delegate whose mirror it is
   * @param folders the shared mailbox's folder keys
   * @param threadIds the conversations
   * @return the summaries found, by thread id
   */
  public Map<String, ThreadSummary> getMailboxThreadSummariesOf(String userId, List<String> folders, Collection<String> threadIds) {
    if (folders == null || folders.isEmpty() || threadIds == null || threadIds.isEmpty()) {
      return new HashMap<>();
    }
    return summarize(emailBoxDao.summarizeThreadsByUserIdAndThreadIdsInFolders(userId, threadIds, folders), Map.of());
  }

  /**
   * Turns the grouped rows into summaries.
   *
   * @param rows {@code [threadId, messageCount, draftCount]} rows
   * @param participants the draft conversations' correspondents, by thread id
   * @return the summaries, by thread id
   */
  private Map<String, ThreadSummary> summarize(List<Object[]> rows, Map<String, List<String>> participants) {
    Map<String, ThreadSummary> summaries = new HashMap<>();
    for (Object[] row : rows) {
      String threadId = (String) row[0];
      // The draft column is a SUM, so it can be null on a dialect that returns no
      // rows to add up; "no drafts" is the honest reading of that.
      boolean hasDraft = row[2] != null && ((Number) row[2]).intValue() > 0;
      summaries.put(threadId,
                    new ThreadSummary(threadId,
                                      ((Number) row[1]).intValue(),
                                      hasDraft,
                                      participants.getOrDefault(threadId, List.of())));
    }
    return summaries;
  }

  /**
   * Who each draft-carrying conversation is with, oldest correspondent first — the
   * names a draft row is labelled with in place of its own sender.
   * <p>
   * Three things happen to the raw rows here rather than in SQL, all of them because
   * SQL is the wrong place for them:
   * <ul>
   * <li>The owner is dropped. Their address is the account binding's, which the
   * database does not know; and it is the sender of every draft and of every sent
   * copy, so a conversation would otherwise name the user to themselves. Gmail says
   * "me" and only ever alongside somebody else — that is a change to how EVERY row
   * of the list is labelled, not just a draft's, and is deliberately not made here.
   * A conversation the owner is alone in therefore contributes no name and the row
   * reads "Draft", which is what Gmail shows for a draft that answers nothing.</li>
   * <li>The same person is folded into one name. A correspondent can be cached both
   * with a display name and without one (a message whose From carries no personal
   * part), which are two different stored senders for one address; a naive list
   * would name them twice, once properly and once as a bare address. The address is
   * the identity, and a name is preferred to an address for it.</li>
   * <li>The order is fixed. The rows come out of a {@code GROUP BY} with no order of
   * their own, and this listing is polled — names that re-shuffle between two polls
   * are a visible flicker. Oldest first is also the order the conversation itself
   * reads in.</li>
   * </ul>
   * The names are resolved exactly as the listing resolves a row's own sender —
   * {@code EmailConnectorUtils.getEmailSender} with no profile lookup, the same
   * arguments {@code fromEntity} passes for a listed row — so a draft row and the
   * conversation's own row cannot end up calling the same person two different
   * things. No directory lookup, no query per name.
   *
   * @param userId the mailbox owner
   * @param userEmail the owner's own address, excluded from every conversation
   * @return a map of thread id to its participant names, holding only the
   *         conversations that carry a draft, never null
   */
  private Map<String, List<String>> getDraftThreadParticipants(String userId, String userEmail) {
    List<Object[]> rows = new ArrayList<>(emailBoxDao.findDraftThreadParticipantsByUserId(userId, MailFolder.HIDDEN_FOLDERS));
    rows.sort(Comparator.comparing((Object[] row) -> (Date) row[2], Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(row -> StringUtils.defaultString((String) row[1])));
    Map<String, Map<String, String>> namesByAddress = new HashMap<>();
    for (Object[] row : rows) {
      String[] senderParts = splitStoredPerson((String) row[1]);
      String address = senderParts[1];
      if (StringUtils.isBlank(address) || StringUtils.equalsIgnoreCase(address, userEmail)) {
        continue;
      }
      // Insertion-ordered, so the map IS the display order once it is filled. Keyed
      // on the address folded with ROOT rather than the default locale: the mailbox
      // is read under whatever locale the server runs in, and a Turkish one folds I
      // to a dotless letter, which would make two spellings of one address two people
      // on some deployments and not on others.
      Map<String, String> names = namesByAddress.computeIfAbsent((String) row[0], threadId -> new LinkedHashMap<>());
      String key = address.toLowerCase(Locale.ROOT);
      // Overwrite only a placeholder — the address standing in for a name we did not
      // have yet — never a real name with a later row's, which would let the last
      // message win over the first.
      if (!names.containsKey(key) || names.get(key).equals(address)) {
        names.put(key, participantName(senderParts));
      }
    }
    Map<String, List<String>> participants = new HashMap<>();
    namesByAddress.forEach((threadId, names) -> participants.put(threadId, List.copyOf(names.values())));
    return participants;
  }

  /**
   * What to call the person behind a stored sender column, as the list calls them.
   * <p>
   * It goes through the same helper the row mapper does instead of reading the name
   * half of the column directly: the helper decodes an encoded display name and
   * falls back to the address when there is none, and a second implementation of
   * that would be a second answer to "what is this person called" on the same
   * screen. No profile is resolved, because a listed row's sender is not resolved
   * either.
   *
   * @param storedSenderParts the {@code [name, address]} of a stored sender column
   * @return the name to show
   */
  @SneakyThrows
  private String participantName(String[] storedSenderParts) {
    EmailSender sender = EmailConnectorUtils.getEmailSender(new InternetAddress(storedSenderParts[1], storedSenderParts[0]),
                                                           false);
    return sender == null ? storedSenderParts[1] : sender.getName();
  }

  /**
   * The number of cached messages per folder, so the list's folder switch can hide
   * folders that have no mail (e.g. Archive on a Gmail account).
   *
   * @param userId the mailbox owner
   * @return a map of folder discriminator to its message count
   */
  public Map<String, Integer> getFolderMessageCounts(String userId) {
    return getFolderCounts(userId).getMessageCounts();
  }

  /**
   * The cached messages of each folder, all of them and the unread ones, from one
   * grouped read (EXO-90415: the full-screen folder column's unread counts ride the
   * folder list the listing already carries).
   *
   * @param userId the mailbox owner
   * @return both counts, by folder discriminator
   */
  public FolderMessageCounts getFolderCounts(String userId) {
    Map<String, Integer> messageCounts = new HashMap<>();
    Map<String, Integer> unreadCounts = new HashMap<>();
    for (Object[] row : emailBoxDao.countMessagesByFolder(userId)) {
      messageCounts.put((String) row[0], ((Number) row[1]).intValue());
      // SUM over a group of at least one row is never null in practice; a dialect that
      // answered null for zero would still mean none unread.
      unreadCounts.put((String) row[0], row[2] == null ? 0 : ((Number) row[2]).intValue());
    }
    if (messageCounts.getOrDefault(MailFolder.DRAFTS, 0) > 0) {
      // A scheduled draft is counted under "Scheduled", not here (EXO-90434). Asked
      // only when the mailbox has drafts at all, so a mailbox without any pays nothing.
      // The unread count is left as the grouped read gave it: no folder column shows
      // the drafts' unread number -- the drafts show in full (EXO-90415).
      messageCounts.put(MailFolder.DRAFTS, (int) emailBoxDao.countUnscheduledByUserIdAndFolder(userId, MailFolder.DRAFTS));
    }
    return new FolderMessageCounts(messageCounts, unreadCounts);
  }

  /**
   * The Drafts folder as the folder list shows it: {@link #getEmails(String, String)} of
   * DRAFTS, less the drafts scheduled to be sent, which the "Scheduled" view lists
   * instead (EXO-90434).
   *
   * @param userId the mailbox owner
   * @return the unscheduled drafts, newest first
   */
  public List<Email> getUnscheduledDrafts(String userId) {
    return toListing(emailBoxDao.findUnscheduledByUserIdAndFolderWithAttachments(userId, MailFolder.DRAFTS), userId);
  }

  /**
   * Some of a user's rows by id, as a listing reads them (drafts keep their body and
   * recipients), keyed by id: what the "Scheduled" view shows of each scheduled draft.
   *
   * @param userId the mailbox owner
   * @param ids the row ids
   * @return the rows found, by id
   */
  public Map<Long, Email> getListedEmailsByIds(String userId, Collection<Long> ids) {
    if (ids == null || ids.isEmpty()) {
      return Map.of();
    }
    Map<Long, Email> emails = new HashMap<>();
    for (Email email : toListing(emailBoxDao.findByUserIdAndIds(userId, ids), userId)) {
      emails.put(email.getId(), email);
    }
    return emails;
  }

  /**
   * All cached messages of a conversation, across every folder (INBOX, SENT,
   * ARCHIVE, DRAFTS) but never TRASH, oldest first — the read model for the
   * conversation reader. Bodies and recipients are loaded so each message renders in
   * full.
   * <p>
   * The folders left out ({@link MailFolder#HIDDEN_FOLDERS}) are the one the user
   * emptied a message into and the one the server quarantined it in. Deleting a
   * message from a conversation and finding it still in that conversation is the
   * defect this read would produce on its own, and it is why the exclusion went in
   * before the folder that fills it — see
   * {@link EmailBoxDAO#findByUserIdAndThreadIdWithAttachments}. A spam reply
   * rendered inside the real conversation it answers is the same defect with a
   * worse payload, which is why Junk joined the same list rather than getting a
   * predicate of its own.
   * <p>
   * Mail reads in the order the query returns it, by date. A DRAFT reads after the
   * message it answers, which its date cannot say and its In-Reply-To can: see
   * {@link EmailThreadingUtils#positionDraftsAfterTheirParent}. Applied here, at the
   * one read every conversation goes through, rather than at its two callers — the
   * order of a read model is part of the read model, the way the participant order
   * of a thread summary already is, and the caller added next would otherwise have to
   * remember.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @param userEmail the owner's own address, for the "me" resolution on each row
   * @return the conversation's messages in reading order, never null
   */
  public List<Email> getEmailsByThreadId(String userId, String threadId, String userEmail) {
    return getEmailsByThreadId(userId, threadId, userEmail, MailFolder.HIDDEN_FOLDERS);
  }

  /**
   * {@link #getEmailsByThreadId(String, String, String)} with the caller's own list of
   * folders to leave out -- for the reader opened FROM the Trash or the Junk folder
   * (EXO-89942), which must see the conversation's copies in that folder and hide the
   * other hidden one only. The default exclusion stays {@link MailFolder#HIDDEN_FOLDERS}
   * for every other read; the caller never passes an empty list, since the JPQL
   * {@code NOT IN} needs at least one value.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @param userEmail the owner's own address, for the "me" resolution
   * @param excludedFolders the folders to leave out, never empty
   * @return the conversation's messages with their attachments, in reading order
   */
  public List<Email> getEmailsByThreadId(String userId, String threadId, String userEmail, List<String> excludedFolders) {
    List<EmailBoxEntity> emailBoxEntities = emailBoxDao.findByUserIdAndThreadIdWithAttachments(userId,
                                                                                               threadId,
                                                                                               excludedFolders);
    return EmailThreadingUtils.positionDraftsAfterTheirParent(emailBoxEntities.stream()
                                                                             .map(emailBoxEntity -> fromEntity(emailBoxEntity,
                                                                                                               true,
                                                                                                               false,
                                                                                                               userId,
                                                                                                               userEmail,
                                                                                                               true,
                                                                                                               true))
                                                                             .toList());
  }

  /**
   * The {@code Message-ID}s of every cached row of a conversation, TRASH and JUNK
   * included — the inventory read, deliberately not the reader's.
   * <p>
   * Its one caller is the on-demand thread completion, which needs to know what it
   * already holds before it goes to the server for what it does not. See
   * {@link EmailBoxDAO#findMailHeaderIdsByUserIdAndThreadId} for why asking
   * {@link #getEmailsByThreadId} instead resurrected deleted mail as an
   * {@code ALL_MAIL} row.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return the conversation's Message-IDs, the hidden folders included, never null
   */
  public List<String> getThreadMessageIdsIncludingTrash(String userId, String threadId) {
    return emailBoxDao.findMailHeaderIdsByUserIdAndThreadId(userId, threadId);
  }

  /**
   * How many of a mailbox's INBOX messages are unread — the badge, before the
   * per-category preference {@code EmailBoxService#countUnreadEmails} may apply.
   * <p>
   * The INBOX alone, and the reason is what the other folders' unread flags mean
   * here: they mirror the server's {@code \Seen} on every synced folder, and the
   * client only marks INBOX messages read. An unread SENT copy, an archived message
   * the user never opened, an ALL_MAIL duplicate — each one would count forever,
   * with nothing on any screen to clear it. TRASH stays out with the rest, for the
   * reason it was excluded first: deleting an unread mail is how people dismiss it,
   * and a badge that kept counting deleted mail would tick back up at the next sync
   * and stay up, with the inbox showing nothing to account for it. Deleting an
   * unread message is a way of reading it.
   *
   * @param userId the mailbox owner
   * @return the number of unread messages in the mailbox's INBOX
   */
  public long countUnreadEmails(String userId) {
    return emailBoxDao.countUnreadByUserIdAndFolder(userId, MailFolder.INBOX);
  }

  /**
   * The unread messages of one folder of a mailbox, by the badge's own predicate --
   * what a shared inbox the user chose to count adds to it (EXO-90546).
   *
   * @param userId the mailbox owner -- for a shared inbox, the delegate whose mirror it is
   * @param folder the folder key, {@code CUSTOM:<id>} for a shared inbox
   * @return the number of unread messages in that folder
   */
  public long countUnreadEmails(String userId, String folder) {
    return emailBoxDao.countUnreadByUserIdAndFolder(userId, folder);
  }

  /**
   * The category links of every unread INBOX message — the rows
   * {@link #countUnreadEmails} counts, each with the ids of the categories it is
   * linked to, for a badge that must leave out the categories the user did not
   * opt into.
   * <p>
   * A projection, not a listing: the ids come from one query and the links from one
   * batched lookup, and nothing here reads a body, an attachment or a sender. The
   * full read ({@code getEmails}) resolves categories per row on top of all that,
   * which for a badge recounted on every change would be an N+1 across a schema
   * boundary for a number nobody is looking at yet. The lookup is asked in slices
   * so an inbox of thousands of unread messages never becomes one {@code IN} list of
   * thousands of ids.
   * <p>
   * A row with no link is present with an empty list — social leaves unlinked ids
   * out of its answer rather than answering an empty list, and "uncategorized" is a
   * case the caller decides on, so it must be able to see it.
   *
   * @param userId the mailbox owner
   * @return the linked category ids by unread INBOX row id, never null
   */
  public Map<Long, List<Long>> getUnreadInboxCategoryIds(String userId) {
    List<Long> unreadIds = emailBoxDao.findUnreadIdsByUserIdAndFolder(userId, MailFolder.INBOX);
    Map<Long, List<Long>> categoryIdsByEmailId = new LinkedHashMap<>();
    for (int from = 0; from < unreadIds.size(); from += CATEGORY_LOOKUP_SLICE) {
      List<Long> slice = unreadIds.subList(from, Math.min(from + CATEGORY_LOOKUP_SLICE, unreadIds.size()));
      Map<String, List<Long>> linked = categoryLinkService.getLinkedIds(EmailCategoryPlugin.OBJECT_TYPE,
                                                                        slice.stream().map(String::valueOf).toList());
      slice.forEach(id -> categoryIdsByEmailId.put(id,
                                                   linked == null ? List.of()
                                                                  : linked.getOrDefault(String.valueOf(id), List.of())));
    }
    return categoryIdsByEmailId;
  }

  /**
   * Deletes mail rows, having first written down the stored files they were the only
   * reference to.
   * <p>
   * The two statements cannot be one, and the order between them is the design rather
   * than a detail. {@link EmailBoxDAO#deleteEmailsByIds} is a bulk JPQL DELETE: no
   * JPA cascade, no entity callback, no loaded instance — the attachment rows go with
   * it through the database's own {@code ON DELETE CASCADE} (changeset 1.0.0-6), and
   * nothing in Java ever observes that happening. So there is nowhere to hang "and
   * free the file", and once the rows are gone nothing anywhere knows which files
   * they named. They have to be read first.
   * <p>
   * Recording BEFORE deleting means a crash in between leaves a marker for a file
   * that is still referenced — harmless, because the sweep verifies before it
   * deletes. The other order would leave bytes in the file store that nothing names
   * and nothing can find: a leak with no record of itself. A note nobody needed beats
   * a file nobody can reach.
   * <p>
   * The owner is not passed in because the caller's rows may span users (the
   * disconnect cleanup) and the marker's user is bookkeeping rather than a key. It is
   * read off the rows about to go.
   *
   * @param emailsIds the mail rows to delete
   */
  public void deleteEmailsByIds(List<Long> emailsIds) {
    if (emailsIds == null || emailsIds.isEmpty()) {
      return;
    }
    List<Long> fileIds = emailAttachmentDAO.findFileIdsByEmailIds(emailsIds);
    if (!fileIds.isEmpty()) {
      recordOrphanFiles(fileIds, ownerOf(emailsIds));
    }
    emailBoxDao.deleteEmailsByIds(emailsIds);
  }

  /**
   * The owner of the first of a set of rows, for the orphan marker's bookkeeping.
   * <p>
   * One lookup for the whole batch rather than one per file: every caller that
   * deletes rows carrying files deletes one user's rows (a draft discarded, a draft
   * sent, one mailbox's sync cleanup), and the marker's user is an attribution, not a
   * key — the sweep frees a file because it was recorded, not because of whose it was.
   *
   * @param emailsIds the rows about to be deleted
   * @return the owner, or null when the rows are already gone
   */
  private String ownerOf(List<Long> emailsIds) {
    return emailBoxDao.findById(emailsIds.get(0)).map(EmailBoxEntity::getUserId).orElse(null);
  }

  /**
   * The bytes behind a commons upload.
   *
   * @param uploadResource the upload the browser produced
   * @return its content, or null when the temporary file cannot be read
   */
  private byte[] readUpload(UploadResource uploadResource) {
    try {
      return IOUtil.getFileContentAsBytes(uploadResource.getStoreLocation());
    } catch (Exception e) {
      LOG.warn("The upload backing a draft attachment could not be read", e);
      return null;
    }
  }

  /**
   * The size of a file the browser uploaded, without reading it.
   *
   * @param uploadId the commons upload
   * @return its size in bytes, 0 when the upload is gone
   */
  public long getUploadSize(String uploadId) {
    UploadResource uploadResource = uploadService.getUploadResource(uploadId);
    return uploadResource == null || uploadResource.getStoreLocation() == null ? 0
                                                                               : new File(uploadResource.getStoreLocation()).length();
  }

  /**
   * The bytes of a file the browser uploaded.
   *
   * @param uploadId the commons upload
   * @return its content, or null when the upload is gone or cannot be read
   */
  public byte[] getUploadBytes(String uploadId) {
    UploadResource uploadResource = uploadService.getUploadResource(uploadId);
    return uploadResource == null || uploadResource.getStoreLocation() == null ? null : readUpload(uploadResource);
  }

  /**
   * The light view contact collection reads: for each cached message of a
   * folder, its sender, To/Cc recipients, the distribution headers and the
   * received date — mapped into partial {@link Email} DTOs (body, attachments
   * and categories left null) so the collection rules run on the same shapes
   * {@link EmailConnectorUtils#getMailType} judges. No profile resolution: the
   * store joins the directory at read time, never at collection time.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @param mailRemoteIds the IMAP UIDs to restrict to, or null for the whole
   *          folder (the backfill pass)
   * @return light {@link Email} DTOs, never null
   */
  public List<Email> getContactSourceEmails(String userId, String folder, List<Long> mailRemoteIds) {
    List<Object[]> rows = mailRemoteIds == null ? emailBoxDao.findContactSourceRowsByUserIdAndFolder(userId, folder)
                                                : mailRemoteIds.isEmpty() ? List.of()
                                                                          : emailBoxDao.findContactSourceRowsByUserIdAndFolderAndUids(userId,
                                                                                                                                      folder,
                                                                                                                                      mailRemoteIds);
    return rows.stream().map(row -> {
      Email email = new Email();
      email.setUserId(userId);
      email.setFolder(folder);
      email.setSender(toLightSender((String) row[0]));
      email.setTo(EmailConnectorUtils.getEmailRecipients(toRecipientsInternetAddresses((String) row[1]), userId, false));
      email.setCc(EmailConnectorUtils.getEmailRecipients(toRecipientsInternetAddresses((String) row[2]), userId, false));
      email.setAutoSubmitted(Boolean.TRUE.equals(row[3]));
      email.setHasListId(Boolean.TRUE.equals(row[4]));
      email.setHasListPost(Boolean.TRUE.equals(row[5]));
      email.setHasListUnsubscribe(Boolean.TRUE.equals(row[6]));
      email.setOriginalSender((String) row[7]);
      email.setReceivedDate((java.util.Date) row[8]);
      return email;
    }).toList();
  }

  /**
   * Decodes the stored {@code name,address} sender string without touching the
   * directory.
   *
   * @param stored the stored sender string
   * @return the sender, or null for a blank value
   */
  private EmailSender toLightSender(String stored) {
    if (StringUtils.isBlank(stored)) {
      return null;
    }
    String[] parts = splitStoredPerson(stored);
    return new EmailSender(StringUtils.isBlank(parts[0]) ? parts[1] : parts[0], parts[1], null, null);
  }

  /**
   * Takes a stored {@code name,address} pair apart, and is the ONLY place that knows
   * how that shape is written — the sender column, each entry of the To/Cc/Bcc/
   * Reply-To columns, the full mapper and the light contact view all come through
   * here, so no two of them can disagree about what a person looks like.
   * <p>
   * Three things it does that the readers used to get wrong, all of which a draft
   * made ordinary rather than theoretical:
   * <ul>
   * <li>It tolerates a value with no comma, and a blank one. The mapper indexed
   * {@code split(",")[1]} with nothing checked, on the reasoning that every row was
   * built from a delivered message and so had a From header. A draft is the first row
   * written HERE, and a blank sender column is written for any DTO that reaches
   * {@code toEntity} without one — after which every read of that row threw, not just
   * the read of its sender.</li>
   * <li>It splits on the LAST comma rather than the first. The address cannot contain
   * one; a display name legitimately can ("Doe, Jane"), and the platform profile name
   * a draft's own sender is stamped with is exactly such a name. Splitting on the
   * first comma handed back that name's tail as the address — which the recipient
   * reader still did, having been fixed nowhere, because it had its own copy of the
   * split.</li>
   * <li>It answers {@link #storedName}, so a column that carries the word
   * {@code null} comes back with no name rather than with that word as one.</li>
   * </ul>
   *
   * @param stored the stored pair, may be null or blank
   * @return {@code [name, address]}, the name null when the column carries none, the
   *         address never null
   */
  private static String[] splitStoredPerson(String stored) {
    if (StringUtils.isBlank(stored)) {
      return new String[] { null, "" };
    }
    int lastComma = stored.lastIndexOf(',');
    if (lastComma < 0) {
      // A single value and no separator: it is the address, which is the only half a
      // message cannot be without.
      return new String[] { null, stored };
    }
    return new String[] { storedName(stored.substring(0, lastComma)), stored.substring(lastComma + 1) };
  }

  /**
   * A display name as it is read from — and written into — a stored
   * {@code name,address} pair, with an absent one answered as null.
   * <p>
   * The four characters {@code null} count as absent, and that is the whole reason
   * this exists. They are what concatenating a null name produced for as long as the
   * writers did it that way, and stopping the writers was not enough: the rows
   * already written keep the word, and a reader that takes it at face value shows it
   * to the user as somebody's name — a chip in the composer reading {@code null},
   * which is what the owner is looking at. Reading it as absent retires those rows
   * without a rewrite, and without a migration that would have to guess whether a
   * person is really called that.
   * <p>
   * Also applied on the WRITE side, so a client that hands the word back (a legacy
   * draft resumed in a browser tab opened before the fix, and saved again) cannot put
   * a fresh one in the table.
   *
   * @param name the name half of a stored pair, may be null
   * @return the name to use, or null when there is none
   */
  private static String storedName(String name) {
    String trimmed = StringUtils.trimToNull(name);
    return NULL_NAME.equals(trimmed) ? null : trimmed;
  }

  /**
   * Writes a sender into the stored {@code name,address} form, the counterpart of
   * {@link #splitStoredPerson}.
   * <p>
   * A missing display name is written as an empty one, never as the four characters
   * {@code null} that string concatenation produces: a name is optional on a message
   * and routinely absent on a draft, and the reader would show that word to the user
   * as the sender's name. {@link #storedName} decides what missing means, so the word
   * cannot get back in through a client that echoes it either.
   *
   * @param sender the sender, may be null
   * @return the column value, never null
   */
  private String toSenderString(EmailSender sender) {
    if (sender == null) {
      return "";
    }
    return StringUtils.defaultString(storedName(sender.getName())) + "," + StringUtils.defaultString(sender.getAddress());
  }

  /**
   * One cached attachment row of one message of one folder.
   * <p>
   * The folder is mandatory rather than defaulted, and deliberately so: see
   * {@link EmailAttachmentDAO#findByMailRemoteIdAndAttachmentIdAndUserIdAndFolder}
   * for what a lookup without it answers. A default here would put the old collision
   * back one layer up, where nobody would see it.
   *
   * @param mailRemoteId the message's IMAP UID within its folder
   * @param attachmentId the attachment's MIME part path
   * @param userId the mailbox owner
   * @param folder the {@link MailFolder} the message is cached under
   * @return the attachment, or null when the user has no such attachment there
   */
  public EmailAttachment getAttachmentByMailRemoteIdAnIdAndUserId(long mailRemoteId,
                                                                  String attachmentId,
                                                                  String userId,
                                                                  String folder) {
    EmailAttachmentEntity emailAttachmentEntity =
                                                emailAttachmentDAO.findByMailRemoteIdAndAttachmentIdAndUserIdAndFolder(mailRemoteId,
                                                                                                                       attachmentId,
                                                                                                                       userId,
                                                                                                                       StringUtils.defaultIfBlank(folder,
                                                                                                                                                  MailFolder.INBOX))
                                                                  .orElse(null);
    return fromEmailAttachmentEntity(emailAttachmentEntity);
  }

  /**
   * The row a message is stored as: the columns its constructor takes positionally,
   * then those set by name -- read receipts, the draft's mailbox and send mode, and the
   * sender-authentication verdicts (the failure of EXO-90841, the DMARC pass of
   * EXO-90893) -- and its attachments.
   *
   * @param email the message
   * @return the row, or null for no message
   */
  private EmailBoxEntity toEntity(Email email) {
    if (email == null) {
      return null;
    } else {
      EmailBoxEntity emailBoxEntity = new EmailBoxEntity(email.getId(),
                                                         email.getMailRemoteId(),
                                                         email.getMailHeaderId(),
                                                         email.getUserId(),
                                                         email.getSubject(),
                                                         email.getContent() != null ? email.getContent().getBody() : null,
                                                         toSenderString(email.getSender()),
                                                         toRecipientsString(email.getTo()),
                                                         toRecipientsString(email.getCc()),
                                                         toRecipientsString(email.getBcc()),
                                                         toRecipientsString(email.getReplyTo()),
                                                         email.getReceivedDate(),
                                                         email.isRead(),
                                                         email.isRecent(),
                                                         null,
                                                         email.getThreadId(),
                                                         email.getInReplyTo(),
                                                         email.getMailReferences(),
                                                         email.getFolder() != null ? email.getFolder() : MailFolder.INBOX,
                                                         email.getThreadIndexRoot(),
                                                         email.isAutoSubmitted(),
                                                         email.isHasListId(),
                                                         email.isHasListPost(),
                                                         email.isHasListUnsubscribe(),
                                                         email.getOriginalSender(),
                                                         email.isStarred(),
                                                         email.getDraftLocalId(),
                                                         email.getDraftState(),
                                                         email.getDraftRevision(),
                                                         email.getDraftUpdatedDate(),
                                                         // What the message said about its own body, on its way to the row.
                                                         // Null only for an Email built without content at all: there is
                                                         // no body to describe, so there is nothing to claim about it.
                                                         // A draft comes through here too, and its body is what the rich
                                                         // editor produced — so this is the one place that records that a
                                                         // draft is HTML, and resuming it depends on the flag landing.
                                                         email.getContent() != null ? email.getContent().isHtml() : null,
                                                         // The read-receipt columns, set by name below.
                                                         false,
                                                         null,
                                                         null,
                                                         false,
                                                         // The draft's mailbox and name, set by name below.
                                                         null,
                                                         null,
                                                         // The authentication verdicts, set by name below.
                                                         null,
                                                         null,
                                                         // The message kind and its failed addresses, set by name below.
                                                         null,
                                                         null);
      emailBoxEntity.setMessageKind(email.getMessageKind());
      emailBoxEntity.setBouncedRecipients(EmailMessageKindUtils.joinRecipients(email.getBouncedRecipients(),
                                                                               BOUNCED_RECIPIENTS_MAX_LENGTH));
      emailBoxEntity.setReadReceiptRequested(email.isReadReceiptRequested());
      emailBoxEntity.setReadReceiptTo(email.getReadReceiptTo());
      emailBoxEntity.setReadReceiptState(email.getReadReceiptState());
      emailBoxEntity.setReadReceiptReturnPathMatch(email.isReadReceiptReturnPathMatch());
      // A draft's mailbox is written by its first save, which is this path (EXO-90595);
      // saveDraft's edit path leaves the column alone, so no later save can move it.
      emailBoxEntity.setDraftDelegationId(email.getSendDelegationId());
      // And the name it is to go out in (EXO-90584), which every later save rewrites.
      emailBoxEntity.setDraftSendMode(email.getSendMode());
      emailBoxEntity.setAuthFailure(email.getContent() != null ? email.getContent().getAuthFailure() : null);
      emailBoxEntity.setDmarcPass(email.getContent() != null ? email.getContent().isDmarcPassed() : null);
      List<EmailAttachmentEntity> attachments = email.getContent() != null
          && email.getContent().getAttachments() != null ? email.getContent().getAttachments().stream().map(attachment -> {
            return toEmailAttachmentEntity(attachment, emailBoxEntity);
          }).toList() : null;
      emailBoxEntity.setAttachments(attachments);
      return emailBoxEntity;
    }
  }

  /**
   * Maps a page of cached rows for a list, asking social once for the categories of the
   * whole page instead of once per row.
   * <p>
   * The per-row call was one query per message: five hundred serial SELECTs to draw a
   * default mailbox, five thousand at the size an administrator may configure, and all
   * of it repeated on every refresh of the list. This is the shape
   * {@link #getThreadSummaries} already uses for the same reason — ask once, then
   * decorate the rows by lookup.
   *
   * @param emailBoxEntities the page's rows
   * @param userId the mailbox owner
   * @return the rows as list DTOs, in the order given
   */
  private List<Email> toListing(List<EmailBoxEntity> emailBoxEntities, String userId) {
    if (emailBoxEntities == null || emailBoxEntities.isEmpty()) {
      return List.of();
    }
    List<String> linkedObjectIds = emailBoxEntities.stream()
                                                   .map(EmailBoxEntity::getId)
                                                   .filter(Objects::nonNull)
                                                   .map(String::valueOf)
                                                   .toList();
    Map<String, List<Long>> linkedCategoryIds = categoryLinkService.getLinkedIds(EmailCategoryPlugin.OBJECT_TYPE,
                                                                                 linkedObjectIds);
    return emailBoxEntities.stream()
                           .map(emailBoxEntity -> fromEntity(emailBoxEntity,
                                                             true,
                                                             true,
                                                             userId,
                                                             null,
                                                             false,
                                                             false,
                                                             linkedCategoryIds))
                           .toList();
  }

  private Email fromEntity(EmailBoxEntity emailBoxEntity,
                           boolean withAttachments,
                           boolean isExcerpt,
                           String userId,
                           String userEmail,
                           boolean withRecipients,
                           boolean withProfile) {
    return fromEntity(emailBoxEntity, withAttachments, isExcerpt, userId, userEmail, withRecipients, withProfile, null);
  }

  /**
   * As above, with the category links of a whole page already in hand.
   * <p>
   * A read of one message looks its categories up itself, which is one query and the
   * right shape for one row. A listing hands the map in: {@link #toListing} asks social
   * once for the page and every row is then a lookup, where before each row was a query
   * of its own — five hundred of them on a default mailbox, five thousand at the size an
   * administrator may configure.
   *
   * @param linkedCategoryIds the page's links keyed by email id, or null to look this
   *          row's up on its own
   */
  @SneakyThrows
  private Email fromEntity(EmailBoxEntity emailBoxEntity,
                           boolean withAttachments,
                           boolean isExcerpt,
                           String userId,
                           String userEmail,
                           boolean withRecipients,
                           boolean withProfile,
                           Map<String, List<Long>> linkedCategoryIds) {
    if (emailBoxEntity == null) {
      return null;
    } else {
      List<EmailAttachment> attachments = withAttachments
          && emailBoxEntity.getAttachments() != null ? emailBoxEntity.getAttachments().stream().map(this::fromEmailAttachmentEntity).filter(Objects::nonNull).toList() : null;
      String body = emailBoxEntity.getBody();
      String excerpt = null;
      if (isExcerpt) {
        // A row with no body at all. Every message this table held before drafts had
        // one — it was fetched from the server with the message — so this parsed the
        // column unguarded, and Jsoup.parse(null) throws. A draft whose author has
        // typed a subject and no text yet is an ordinary draft, and one of them made
        // the whole folder listing answer 500 (and the cached search, and the
        // disconnect cleanup, which map the same way). An empty body has an empty
        // excerpt, which is what the list already renders as "no content".
        excerpt = StringUtils.isBlank(body) ? "" : excerptOf(body);
      }
      // isExcerpt marks a LIST read — the caller wants a preview, not the message. The
      // list renders one truncated line of the excerpt and never reads the body, so
      // carrying it would ship every cached message's HTML to the browser twice over
      // (once raw, once as the text pulled out of it) for a pane that shows neither.
      //
      // Drafts keep theirs: the composer resumes one straight from the row it was
      // listed in (the list item emits `resume-draft` with the row itself), so a draft
      // without its body reopens empty. Decided from the row rather than at the call
      // site, for the reason the recipient block below already gives — "a draft is
      // always read whole" is a property of the row, and the next read path added
      // should not have to remember it.
      boolean listedWithoutBody = isExcerpt && StringUtils.isBlank(emailBoxEntity.getDraftLocalId());
      EmailContent content = new EmailContent(listedWithoutBody ? null : body, excerpt, attachments);
      content.setHtml(isHtmlBody(emailBoxEntity));
      content.setAuthFailure(emailBoxEntity.getAuthFailure());
      content.setDmarcPassed(Boolean.TRUE.equals(emailBoxEntity.getDmarcPass()));
      String[] emailSenderParts = splitStoredPerson(emailBoxEntity.getSender());
      InternetAddress emailSenderAddress = new InternetAddress(emailSenderParts[1], emailSenderParts[0]);
      String linkedObjectId = String.valueOf(emailBoxEntity.getId());
      // An id absent from the page's map has no categories — social leaves it out rather
      // than answering an empty list, so "not linked" and "not asked for" stay different
      // things there and collapse to the same empty list here.
      List<Long> categoryIds = linkedCategoryIds != null
          ? linkedCategoryIds.getOrDefault(linkedObjectId, List.of())
          : categoryLinkService.getLinkedIds(new CategoryObject(EmailCategoryPlugin.OBJECT_TYPE, linkedObjectId, 0));
      Email email = new Email(emailBoxEntity.getId(),
                              emailBoxEntity.getMailRemoteId(),
                              emailBoxEntity.getMailHeaderId(),
                              emailBoxEntity.getUserId(),
                              userEmail,
                              emailBoxEntity.getSubject(),
                              content,
                              emailBoxEntity.getReceivedDate(),
                              EmailConnectorUtils.getEmailSender(emailSenderAddress, withProfile, userId),
                              emailBoxEntity.isRead(),
                              emailBoxEntity.isRecent(),
                              null,
                              null,
                              null,
                              null,
                              categoryIds,
                              null,
                              emailBoxEntity.getThreadId(),
                              emailBoxEntity.getInReplyTo(),
                              emailBoxEntity.getMailReferences(),
                              emailBoxEntity.getFolder(),
                              emailBoxEntity.getThreadIndexRoot(),
                              emailBoxEntity.isAutoSubmitted(),
                              emailBoxEntity.isHasListId(),
                              emailBoxEntity.isHasListPost(),
                              emailBoxEntity.isHasListUnsubscribe(),
                              emailBoxEntity.getOriginalSender(),
                              emailBoxEntity.isStarred(),
                              emailBoxEntity.getDraftLocalId(),
                              emailBoxEntity.getDraftState(),
                              emailBoxEntity.getDraftRevision(),
                              emailBoxEntity.getDraftUpdatedDate(),
                              // Stored attachments are not read here. They live on
                              // content.attachments like every other attachment of a
                              // row; this field exists only so the send path can hand
                              // the draft's own files to the message builder.
                              null, false, null, null, null,
                              // The read-receipt fields, set below by name.
                              false, null, null, false, null, null, null,
                              // The draft's mailbox (EXO-90595) and name (EXO-90584), set by name below.
                              null, null, null,
                              // The message kind (EXO-91995), set by name below.
                              null, null,
                              // Said by a dropped draft save only (EXO-98514).
                              null);
      email.setMessageKind(emailBoxEntity.getMessageKind());
      email.setBouncedRecipients(EmailMessageKindUtils.splitRecipients(emailBoxEntity.getBouncedRecipients()));
      if (email.getSender() != null) {
        // The row's own verdict, for the list (EXO-90893): a brand logo the page learnt
        // for this address is shown on a row that passed DMARC and failed nothing only.
        email.getSender().setDomainVerified(content.isDmarcPassed() && StringUtils.isBlank(content.getAuthFailure()));
      }
      email.setReadReceiptRequested(emailBoxEntity.isReadReceiptRequested());
      email.setReadReceiptTo(emailBoxEntity.getReadReceiptTo());
      email.setReadReceiptState(emailBoxEntity.getReadReceiptState());
      email.setReadReceiptReturnPathMatch(emailBoxEntity.isReadReceiptReturnPathMatch());
      // The mailbox a draft was written in (EXO-90595), on every read of it.
      email.setSendDelegationId(emailBoxEntity.getDraftDelegationId());
      // And the name it is to go out in (EXO-90584).
      email.setSendMode(emailBoxEntity.getDraftSendMode());

      // A draft carries its recipients on EVERY read, whatever the caller asked for.
      //
      // Not a convenience: the caller that asks for a listing without them is the
      // folder list, and a listing row shows a sender, a subject and an excerpt, so
      // leaving them out was right for as long as a row was mail. A draft row is not
      // only rendered — it is RESUMED from, straight out of the list, and the composer
      // fills its recipient fields from what it was handed. Handed a row without them
      // it showed none, and the first autosave wrote that emptiness back over the
      // stored ones: the user's draft lost the people it was addressed to by being
      // opened. Verified on a live mailbox, on drafts imported with recipients whose
      // rows came back with none after a resume.
      //
      // Here rather than at the four call sites, because "a draft is always read whole"
      // is a property of the row and not of who is asking — the next read path added
      // would otherwise have to remember, and this one did not.
      if (withRecipients || StringUtils.isNotBlank(emailBoxEntity.getDraftLocalId())) {
        InternetAddress[] emailToRecipientsInternetAddresses = toRecipientsInternetAddresses(emailBoxEntity.getTo());
        InternetAddress[] emailCcRecipientsInternetAddresses = toRecipientsInternetAddresses(emailBoxEntity.getCc());
        InternetAddress[] emailBccRecipientsInternetAddresses = toRecipientsInternetAddresses(emailBoxEntity.getBcc());
        InternetAddress[] emailReplyToRecipientsInternetAddresses = toRecipientsInternetAddresses(emailBoxEntity.getReplyTo());
        email.setTo(EmailConnectorUtils.getEmailRecipients(emailToRecipientsInternetAddresses, userId, withProfile));
        email.setCc(EmailConnectorUtils.getEmailRecipients(emailCcRecipientsInternetAddresses, userId, withProfile));
        email.setBcc(EmailConnectorUtils.getEmailRecipients(emailBccRecipientsInternetAddresses, userId, withProfile));
        email.setReplyTo(EmailConnectorUtils.getEmailRecipients(emailReplyToRecipientsInternetAddresses, userId, false));
      }
      return email;
    }
  }

  /**
   * The one line of text the list shows under a subject.
   * <p>
   * Only the head of the body is parsed. The excerpt is a preview — the list renders a
   * single CSS-truncated line of it — so the rest of the message can never reach the
   * screen, and building a whole HTML DOM to throw all but its first sentence away is
   * the sort of work that goes unnoticed until the row count grows. A mailbox caches a
   * thousand messages by default and may be configured for five thousand.
   * <p>
   * The prefix is cut generously enough that the line is full even when the message
   * opens with markup rather than words — a signature image, a tracking pixel, a table
   * wrapper — and Jsoup is content to parse a fragment, so a tag cut in half costs the
   * excerpt nothing.
   *
   * @param body the stored body, never blank
   * @return the excerpt, trimmed
   */
  private String excerptOf(String body) {
    String head = body.length() > EXCERPT_SOURCE_LENGTH ? body.substring(0, EXCERPT_SOURCE_LENGTH) : body;
    String text = Jsoup.parse(head).text().trim();
    return text.length() > EXCERPT_MAX_LENGTH ? text.substring(0, EXCERPT_MAX_LENGTH).trim() : text;
  }

  /**
   * Whether a cached row's body is HTML.
   * <p>
   * The row's own answer whenever it has one — that is the message's declared
   * Content-Type, recorded at sync. A row cached before the column existed was never
   * asked, so its body is read instead; that fallback is the only guessing left in the
   * whole path, it applies to no row written from now on, and those rows leave the cache
   * as the sync window moves past them.
   *
   * @param emailBoxEntity the cached row
   * @return true when the body should be rendered as HTML
   */
  private boolean isHtmlBody(EmailBoxEntity emailBoxEntity) {
    return emailBoxEntity.getHtml() != null ? emailBoxEntity.getHtml()
                                            : EmailConnectorUtils.looksLikeHtml(emailBoxEntity.getBody());
  }

  private EmailAttachmentEntity toEmailAttachmentEntity(EmailAttachment emailAttachment, EmailBoxEntity emailBoxEntity) {
    if (emailAttachment == null || emailAttachment.getName() == null) {
      return null;
    } else {
      // No file id and no size: this path builds the attachments of a message MIRRORED
      // from the server, whose bytes stay on the server and are fetched on demand. A
      // draft's own file goes through addDraftAttachment, which is the only writer of
      // those two columns.
      return new EmailAttachmentEntity(emailAttachment.getId(),
                                       emailBoxEntity,
                                       emailAttachment.getAttachmentRemoteId(),
                                       emailAttachment.getName(),
                                       emailAttachment.getMimeType(),
                                       null,
                                       null);
    }
  }

  /**
   * Maps one attachment row, carrying its message's UID and FOLDER with it, and the
   * local id of its draft when it belongs to one.
   * <p>
   * The folder travels on the attachment because a UID is meaningless without one
   * (IMAP numbers them per folder), and every consumer that goes back for the bytes
   * addresses the attachment rather than the message it came from. Reading it here,
   * in the one mapper, is what stops each of those consumers having to remember —
   * and reading it wrong is exactly how an attachment on a Sent message could not be
   * downloaded at all.
   * <p>
   * The draft's local id travels for the same reason and answers the same kind of
   * failure. A draft's file is addressed by its draft, not by (UID, part path): a
   * draft never uploaded has no UID, and a file attached here has no part path. Left
   * off, the front end could only build the message address out of the two nulls, and
   * a draft's image previewed blank.
   *
   * @param emailAttachmentEntity the row, may be null
   * @return the attachment, or null when the row is
   */
  private EmailAttachment fromEmailAttachmentEntity(EmailAttachmentEntity emailAttachmentEntity) {
    if (emailAttachmentEntity == null) {
      return null;
    } else {
      return new EmailAttachment(emailAttachmentEntity.getId(),
                                 emailAttachmentEntity.getEmail().getMailRemoteId(),
                                 emailAttachmentEntity.getAttachmentRemoteId(),
                                 emailAttachmentEntity.getName(),
                                 emailAttachmentEntity.getMimeType(),
                                 null,
                                 emailAttachmentEntity.getEmail().getFolder(),
                                 emailAttachmentEntity.getFileId(),
                                 emailAttachmentEntity.getFileSize(),
                                 emailAttachmentEntity.getEmail().getDraftLocalId());
    }
  }

  /**
   * Writes recipients into the stored {@code name,address;name,address} form.
   * <p>
   * A recipient with no display name is written with an empty one. It used to be
   * written with the four characters {@code null} — the result of concatenating a
   * null — which the reader then handed back as the person's name, because a
   * recipient parsed out of a delivered message always had a name to write there.
   * The composer sends addresses alone (a half-typed address has no name yet), so
   * every draft ever saved carried {@code null} as the name of everyone it was
   * addressed to.
   * <p>
   * What counts as missing is {@link #storedName}'s to say, and it counts that word
   * as missing: the composer reads a draft's recipients back into its chips and saves
   * them again, so a row written before this was fixed would otherwise write its own
   * {@code null} back out on the next autosave and outlive the fix.
   *
   * @param recipients the recipients, may be null or empty
   * @return the column value, never null
   */
  private String toRecipientsString(List<EmailRecipient> recipients) {
    if (recipients == null || recipients.isEmpty()) {
      return "";
    }
    return recipients.stream()
                     .map(recipient -> StringUtils.defaultString(storedName(recipient.getName())) + ","
                         + StringUtils.defaultString(recipient.getAddress()))
                     .collect(Collectors.joining(";"));
  }

  /**
   * Reads back what {@link #toRecipientsString} wrote.
   * <p>
   * An entry with no address is dropped rather than returned as a nameless,
   * addressless recipient: a recipient IS an address, and the caller renders what
   * comes back — an entry with nothing in it draws an empty chip nobody can act on.
   * Missing names are handed on as missing on purpose, so the display-name resolution
   * downstream (the platform profile, else the address itself) gets its chance — and
   * a stored {@code null} counts as missing, which is what retires the rows written
   * while the writer was still producing that word, with no re-save and no migration.
   * <p>
   * Each entry goes through {@link #splitStoredPerson} rather than through a split of
   * its own. It had one — on the FIRST comma, where the sender's reader had already
   * been moved to the last — so a recipient whose name carries a comma came back
   * addressed to the tail of their own name. Two readers of one written form is how
   * the same defect got fixed on one of them and stayed on the other.
   *
   * @param recipientsString the stored column, may be null or blank
   * @return the addresses, never null
   */
  private static InternetAddress[] toRecipientsInternetAddresses(String recipientsString) {
    if (recipientsString == null || recipientsString.trim().isEmpty()) {
      return new InternetAddress[0];
    }
    return Arrays.stream(recipientsString.split(";")).map(entry -> {
      String[] parts = splitStoredPerson(entry);
      String address = parts[1];
      if (StringUtils.isBlank(address)) {
        return null;
      }
      try {
        return new InternetAddress(address, parts[0]);
      } catch (Exception e) {
        return null;
      }
    }).filter(Objects::nonNull).toArray(InternetAddress[]::new);
  }
}
