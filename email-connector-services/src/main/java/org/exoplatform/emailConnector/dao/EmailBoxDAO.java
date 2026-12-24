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
package org.exoplatform.emailConnector.dao;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.emailConnector.entity.EmailBoxEntity;
import org.exoplatform.emailConnector.model.DraftState;
import org.exoplatform.emailConnector.model.ReadReceiptState;

public interface EmailBoxDAO extends JpaRepository<EmailBoxEntity, Long> {

  /**
   * Every cached row of a mailbox, every folder, no exception — the TOTAL read.
   * <p>
   * It has one caller and must keep having one: the cleanup that wipes a mailbox
   * when the account is disconnected or rebound. Totality is the requirement there,
   * not an accident of how the query happens to be written. A folder left out here
   * is a set of rows that outlives the account they belonged to — deleted mail
   * surviving the deletion of the mailbox it was deleted in, invisible to every
   * screen and to the user who thought they had disconnected.
   * <p>
   * Anything that SHOWS mail must use
   * {@link #findByUserIdExcludingFoldersWithAttachments} instead. The two exist
   * separately for exactly that reason: one question is "what belongs to this user"
   * and the other is "what may this user be shown", and they stopped having the same
   * answer the day Trash started being cached.
   *
   * @param userId the mailbox owner
   * @return every one of the user's cached messages with their attachments, newest
   *         first
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByUserIdWithAttachments(@Param("userId")
  String userId);

  /**
   * The same read as {@link #findByUserIdWithAttachments} minus the hidden folders,
   * always {@link org.exoplatform.emailConnector.model.MailFolder#HIDDEN_FOLDERS}
   * (Trash and Junk) — the whole mailbox as it may be SHOWN.
   * <p>
   * This is what the cached search reads. A search that offers back the mail the
   * user threw away is the same defect as a conversation redisplaying it, only
   * further from the delete that caused it and therefore harder to recognise: the
   * hit does not say which folder it came from, so a deleted message simply looks
   * like a message.
   * <p>
   * A separate query rather than a flag on the total read, because the two callers
   * want opposite things and a boolean parameter would let a future one get the
   * default wrong in silence. See {@link #findByUserIdAndThreadIdWithAttachments}
   * for why the exclusion is a parameter and why a plain inequality is safe on this
   * column.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders to leave out, always
   *          {@code MailFolder.HIDDEN_FOLDERS}
   * @return the user's showable cached messages with their attachments, newest first
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.folder NOT IN :excludedFolders ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByUserIdExcludingFoldersWithAttachments(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders);

  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.folder = :folder ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByUserIdAndFolderWithAttachments(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The predicate that keeps a scheduled draft out of the Drafts folder: a draft with a
   * row in the schedule table is listed and counted under "Scheduled" instead, and must
   * not be offered for editing while it waits. Served by the unique index on
   * {@code EMAIL_SCHEDULED_SEND.EMAIL_ID}.
   */
  String NOT_SCHEDULED = "NOT EXISTS (SELECT scheduled.id FROM EmailScheduledSendEntity scheduled WHERE scheduled.emailId = email.id)";

  /**
   * A folder's cached messages as the list shows them, scheduled drafts left out (see
   * {@link #NOT_SCHEDULED}); the same read as {@link #findByUserIdAndFolderWithAttachments}
   * otherwise.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the rows, newest first
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.folder = :folder AND "
      + NOT_SCHEDULED + " ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findUnscheduledByUserIdAndFolderWithAttachments(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * How many of a folder's cached messages the list shows, scheduled drafts left out.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the count
   */
  @Query("SELECT COUNT(email.id) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND "
      + NOT_SCHEDULED)
  long countUnscheduledByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * Which of some drafts still wait in the user's Drafts folder: a draft sent or deleted
   * is no longer there, and a scheduled one is left out (see {@link #NOT_SCHEDULED})
   * (EXO-98147).
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator, {@code MailFolder.DRAFTS}
   * @param draftLocalIds the drafts' handles, never empty
   * @return the handles of those that wait there
   */
  @Query("SELECT email.draftLocalId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder"
      + " AND email.draftLocalId IN :draftLocalIds AND " + NOT_SCHEDULED)
  List<String> findUnscheduledDraftLocalIds(@Param("userId")
  String userId, @Param("folder")
  String folder, @Param("draftLocalIds")
  Collection<String> draftLocalIds);

  /**
   * Some of a user's rows by id, for the "Scheduled" view to show what each scheduled
   * draft says. Owner-scoped: an id that is not the user's answers nothing. The
   * attachments are fetched with the rows, like every other read the listing mapper is
   * given: that mapper reads them, and the view's REST thread holds no session to load
   * them lazily. No DISTINCT, like its sibling fetch-join reads: Oracle refuses one over
   * the CLOB columns of this table, and Hibernate already de-duplicates the rows of a
   * collection fetch.
   *
   * @param userId the mailbox owner
   * @param ids the row ids
   * @return the rows found
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.id IN :ids")
  List<EmailBoxEntity> findByUserIdAndIds(@Param("userId")
  String userId, @Param("ids")
  Collection<Long> ids);

  /**
   * The whole cached mailbox WITHOUT its attachments, for the search over cached mail.
   * <p>
   * A separate query rather than reusing {@link #findByUserIdWithAttachments}: that one
   * joins every attachment row of every message, and the search reads none of them. This
   * read answers the platform's unified search bar, which asks every connector on each
   * search, so it runs for every user on searches that have nothing to do with mail.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders to leave out, always
   *          {@code MailFolder.HIDDEN_FOLDERS}
   * @return the showable cached messages, newest first, attachments not fetched
   */
  @Query("SELECT email FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder NOT IN :excludedFolders ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByUserIdForSearch(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders);

  /**
   * The keys of the owner's starred messages outside the given folders: the read the
   * Favorites drawer is reconciled from, which needs no body and no attachment.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders left out (MailFolder.NOT_FAVORITED_FOLDERS)
   * @return rows of {@code [id, folder, mailHeaderId, mailRemoteId]}, newest first
   */
  @Query("SELECT email.id, email.folder, email.mailHeaderId, email.mailRemoteId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.starred = true AND email.folder NOT IN :excludedFolders ORDER BY email.receivedDate DESC")
  List<Object[]> findStarredKeysByUserIdExcludingFolders(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders);

  /**
   * The keys of the owner's starred copies of one message -- the rows carrying its
   * Message-ID -- outside the given folders: what a favorite's removal unstars, read
   * without going through every starred row of the mailbox.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID the copies share
   * @param excludedFolders the folders left out (MailFolder.NOT_FAVORITED_FOLDERS)
   * @return rows of {@code [id, folder, mailHeaderId, mailRemoteId]}, newest first
   */
  @Query("SELECT email.id, email.folder, email.mailHeaderId, email.mailRemoteId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.starred = true AND email.folder NOT IN :excludedFolders ORDER BY email.receivedDate DESC")
  List<Object[]> findStarredKeysByUserIdAndMailHeaderIdExcludingFolders(@Param("userId")
  String userId, @Param("mailHeaderId")
  String mailHeaderId, @Param("excludedFolders")
  List<String> excludedFolders);

  /**
   * The owner's cached copies of some messages, by their Message-IDs, outside the given
   * folders, as the light rows a list of mails shows: what the mailbox's "Suggestions"
   * view lists (EXO-90851). No body, no attachment. Never called with an empty list of
   * Message-IDs -- an empty {@code IN} is not valid SQL everywhere --; the mailbox's
   * pending cap on suggestions bounds it.
   *
   * @param userId the mailbox owner
   * @param mailHeaderIds the Message-IDs, not empty
   * @param excludedFolders the folders left out, not empty
   * @return rows of {@code [id, folder, mailHeaderId, mailRemoteId, subject, sender,
   *         receivedDate, read, starred, threadId]}, newest first
   */
  @Query("SELECT email.id, email.folder, email.mailHeaderId, email.mailRemoteId, email.subject, email.sender, email.receivedDate,"
      + " email.read, email.starred, email.threadId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId IN :mailHeaderIds"
      + " AND email.folder NOT IN :excludedFolders AND email.draftLocalId IS NULL ORDER BY email.receivedDate DESC, email.id DESC")
  List<Object[]> findListedByUserIdAndMailHeaderIds(@Param("userId")
  String userId, @Param("mailHeaderIds")
  Collection<String> mailHeaderIds, @Param("excludedFolders")
  Collection<String> excludedFolders);

  /**
   * Some folders of the cached mailbox WITHOUT their attachments, for the search over
   * cached mail: the folders of the mailboxes shared with the user that the unified
   * search reads (EXO-90554). Never called with an empty list -- an empty {@code IN}
   * is not valid SQL everywhere.
   *
   * @param userId the user whose mirror it is
   * @param folders the {@code CUSTOM:<id>} keys to read
   * @return their cached messages, newest first, attachments not fetched
   */
  @Query("SELECT email FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder IN :folders ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByUserIdAndFoldersForSearch(@Param("userId")
  String userId, @Param("folders")
  Collection<String> folders);

  /**
   * One page of a mailbox's cached messages whose subject or sender contains a
   * keyword, for the editors' "/mail" link picker.
   * <p>
   * A projection, not the entity: the picker shows a subject and nothing else, so
   * neither the body nor the attachments are read. The sender column stores
   * {@code name,address}, so one {@code LIKE} on it matches the name and the
   * address alike. Both sides are lowered, the pattern by the caller, so the match
   * is case-insensitive on every database whatever its collation. The escape
   * character is {@code !}, not a backslash, which MySQL would read as the escape
   * of the SQL string literal itself.
   *
   * @param userId the mailbox owner: only their own rows are read
   * @param excludedFolders the folders never offered (drafts, trash, junk)
   * @param pattern the lower-cased {@code %keyword%} pattern, its {@code %},
   *          {@code _} and {@code !} escaped with {@code !}
   * @param offset how many matches to skip
   * @param limit how many matches at most
   * @return rows of {@code [id, subject, sender, receivedDate]}, newest first
   */
  @Query("SELECT email.id, email.subject, email.sender, email.receivedDate FROM EmailBoxEntity email"
      + " WHERE email.userId = :userId AND email.folder NOT IN :excludedFolders"
      + " AND (LOWER(email.subject) LIKE :pattern ESCAPE '!' OR LOWER(email.sender) LIKE :pattern ESCAPE '!')"
      + " ORDER BY email.receivedDate DESC, email.id DESC LIMIT :limit OFFSET :offset")
  List<Object[]> findLinkCandidatesByUserId(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders, @Param("pattern")
  String pattern, @Param("offset")
  int offset, @Param("limit")
  int limit);

  /**
   * One message of a mailbox sent from an address, if there is any (EXO-90891): what
   * lets the mail list name the owner of a connected mailbox only to a user who holds
   * mail from it. The sender column stores {@code name,address}, or the address alone;
   * both sides are lowered, so the match ignores case on every database.
   *
   * @param userId the mailbox owner: only their own rows are read
   * @param pattern the lower-cased {@code %,address} pattern, its {@code %}, {@code _}
   *          and {@code !} escaped with {@code !}
   * @param address the lower-cased address, for a column holding it alone
   * @return the id of one such message, or an empty list
   */
  @Query("SELECT email.id FROM EmailBoxEntity email WHERE email.userId = :userId"
      + " AND (LOWER(email.sender) LIKE :pattern ESCAPE '!' OR LOWER(email.sender) = :address) LIMIT 1")
  List<Long> findOneIdBySenderAddress(@Param("userId")
  String userId, @Param("pattern")
  String pattern, @Param("address")
  String address);

  /**
   * One message of a mailbox sent from an address that the receiving server vouched
   * for, if there is any (EXO-90893): DMARC passed for its domain and no sender check
   * failed. What lets the mail list offer the brand logo of an address only to a user
   * who holds genuine mail from it. Matched as {@link #findOneIdBySenderAddress}.
   *
   * @param userId the mailbox owner: only their own rows are read
   * @param pattern the lower-cased {@code %,address} pattern, its {@code %}, {@code _}
   *          and {@code !} escaped with {@code !}
   * @param address the lower-cased address, for a column holding it alone
   * @return the id of one such message, or an empty list
   */
  @Query("SELECT email.id FROM EmailBoxEntity email WHERE email.userId = :userId AND email.dmarcPass = TRUE"
      + " AND email.authFailure IS NULL"
      + " AND (LOWER(email.sender) LIKE :pattern ESCAPE '!' OR LOWER(email.sender) = :address) LIMIT 1")
  List<Long> findOneVerifiedIdBySenderAddress(@Param("userId")
  String userId, @Param("pattern")
  String pattern, @Param("address")
  String address);

  /**
   * The newest rows of a folder whose DMARC verdict was never recorded (EXO-90909):
   * cached before changeset 1.0.0-exo-90893-01, so the list cannot offer their sender's brand
   * logo. The key projection {@code [id, folder, mailHeaderId, mailRemoteId, sender]}
   * the verdict is filled in from.
   *
   * @param userId the mailbox owner: only their own rows are read
   * @param folder the folder discriminator
   * @param pageable how many, the newest first
   * @return the rows' keys and senders
   */
  @Query("SELECT email.id, email.folder, email.mailHeaderId, email.mailRemoteId, email.sender FROM EmailBoxEntity email"
      + " WHERE email.userId = :userId AND email.folder = :folder AND email.dmarcPass IS NULL ORDER BY email.receivedDate DESC, email.id DESC")
  List<Object[]> findWithoutDmarcVerdict(@Param("userId")
  String userId, @Param("folder")
  String folder, Pageable pageable);

  /**
   * Records the DMARC verdict of rows that had none (EXO-90909); a row given one
   * meanwhile, by a sync, keeps its own.
   *
   * @param userId the mailbox owner: only their own rows are written
   * @param ids the rows
   * @param dmarcPass the verdict
   * @return how many rows were written
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.dmarcPass = :dmarcPass WHERE email.userId = :userId AND email.id IN :ids AND email.dmarcPass IS NULL")
  int setDmarcVerdict(@Param("userId")
  String userId, @Param("ids")
  Collection<Long> ids, @Param("dmarcPass")
  boolean dmarcPass);

  /**
   * The starred subset of a folder, for the list's starred filter. A dedicated query
   * rather than a flag on {@link #findByUserIdAndFolderWithAttachments} so the common
   * unfiltered listing keeps its exact plan, and the filter runs in SQL instead of
   * dragging the whole folder (bodies included) through the persistence layer to keep
   * a fraction of it.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the folder's starred messages with their attachments, newest first
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.folder = :folder AND email.starred = true ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findStarredByUserIdAndFolderWithAttachments(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * Every cached message of one conversation, across every folder, oldest first —
   * the read model behind the conversation reader.
   * <p>
   * Every folder EXCEPT the hidden ones, which are always
   * {@link org.exoplatform.emailConnector.model.MailFolder#HIDDEN_FOLDERS}: Trash
   * and Junk. Reading a conversation is the read a deleted message must never come
   * back through — the user deleted it out of this very conversation, and a reader
   * with no folder predicate would put it straight back in the moment Trash starts
   * being cached. A quarantined message is the same leak with worse content: a
   * phishing reply to a real thread, rendered inside that thread as though it
   * belonged there. The other browsable folders stay in, which is the whole point of
   * a cross-folder reader — a sent reply and a previously-archived message belong in
   * the conversation they are part of.
   * <p>
   * The exclusion is a bound list rather than {@code 'TRASH'} / {@code 'JUNK'}
   * literals so the excluded set lives in exactly one place ({@code MailFolder}), the
   * way every other folder-scoped query in this interface takes its folder from the
   * caller. It is not a choice offered to the caller: the storage layer passes the
   * constant, and there is no read of a conversation that should be given a
   * different answer. A list from the start, even when it held one folder, so the
   * second hidden folder was one constant and no query — and a third will be too.
   * <p>
   * {@code FOLDER} is {@code NOT NULL} in the schema (changeset 1.0.0-20, default
   * {@code INBOX}), so {@code NOT IN} cannot silently drop a row the way it would on
   * a nullable column — where {@code folder NOT IN (...)} is UNKNOWN, not true, for
   * every null.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @param excludedFolders the folders to leave out, always
   *          {@code MailFolder.HIDDEN_FOLDERS}
   * @return the conversation's messages with their attachments, oldest first
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.threadId = :threadId AND email.folder NOT IN :excludedFolders ORDER BY email.receivedDate ASC")
  List<EmailBoxEntity> findByUserIdAndThreadIdWithAttachments(@Param("userId")
  String userId, @Param("threadId")
  String threadId, @Param("excludedFolders")
  List<String> excludedFolders);

  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId = :mailRemoteId ORDER BY email.receivedDate DESC")
  EmailBoxEntity findByMailRemoteIdAndUserIdAndFolder(@Param("mailRemoteId")
  long mailRemoteId, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * Deletes every cached row of a mailbox, every folder, no exception — TRASH with
   * the rest. Deleted mail must not outlive the account it was deleted in.
   *
   * @param userId the mailbox owner
   */
  void deleteByUserId(String userId);

  @Transactional
  @Modifying
  @Query("DELETE FROM EmailBoxEntity email WHERE email.id IN :ids")
  void deleteEmailsByIds(@Param("ids")
  List<Long> ids);

  /**
   * Counts the unread emails of ONE folder of the locally synced mirror — always
   * {@link org.exoplatform.emailConnector.model.MailFolder#INBOX}, the badge. Never
   * reaches the IMAP server: the badge reflects what the platform already knows.
   * <p>
   * An equality, not a list of exclusions, because the folders that must not count
   * are every folder but one. The {@code read} column mirrors the server's
   * {@code \Seen} flag on every synced folder, and only the INBOX has a screen that
   * clears it: a SENT copy the server appended without {@code \Seen}, an archived
   * message the user never opened, an ALL_MAIL row (a duplicate of another folder's
   * message by construction), a server-side draft — none of them can be marked read
   * from here, so each one counts forever, with nothing on screen to account for it.
   * The badge landed INBOX-scoped for exactly this reason (EXO-88554), a squashed
   * re-land widened it back to "every folder", and the Trash work then narrowed it
   * only to {@code <> TRASH} because no test ever put an unread SENT row in front
   * of the count. {@code EmailBoxBadgeScopeStorageTest} does now.
   * <p>
   * TRASH stays out as a consequence rather than as a rule of its own, and the
   * reason it was excluded first still holds: deleting an unread mail is how most
   * people dismiss one, the message keeps its unread flag on the way to the server's
   * Trash, and a count that reached that folder would take it back the moment it is
   * cached. The folder is a bound parameter, not a literal, for the reason
   * {@link #findByUserIdAndThreadIdWithAttachments} gives: its name lives in
   * {@code MailFolder} alone, and the storage layer passes the constant.
   *
   * @param  userId the mailbox owner
   * @param  folder the folder that counts: {@code MailFolder.INBOX}, or the
   *                {@code CUSTOM:<id>} key of a shared inbox the user counts in their
   *                badge (EXO-90546)
   * @return        the number of unread emails in that folder
   */
  @Query("SELECT COUNT(email) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND (email.read IS NULL OR email.read = FALSE)")
  long countUnreadByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The ids of the unread rows of one folder — the same rows
   * {@link #countUnreadByUserIdAndFolder} counts, as ids rather than as a number,
   * for the badge of a user who narrowed their notifications to selected categories.
   * <p>
   * A projection on purpose: the only thing the category filter needs from a row is
   * its id, to look the category links up by. Reading the entities instead would
   * carry every body through the mapper, and the mapper resolves categories per row
   * — the N+1 the listing already refuses to pay ({@code EmailBoxStorage#toListing}).
   * Unpaged, and bounded all the same: the INBOX mirror never holds more rows than
   * the configured cache window ({@code EmailConnectorService#getEmailBoxCacheSize},
   * the sync's own trim), so the list is at most that window, and the storage
   * slices it before asking social for the links.
   *
   * @param  userId the mailbox owner
   * @param  folder the one folder that counts, always {@code MailFolder.INBOX}
   * @return        the ids of that folder's unread rows, never null
   */
  @Query("SELECT email.id FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND (email.read IS NULL OR email.read = FALSE)")
  List<Long> findUnreadIdsByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.read = :readStatus WHERE email.mailRemoteId IN :mailRemoteIds AND email.userId = :userId AND email.folder = :folder AND (email.read IS NULL OR email.read <> :readStatus)")
  void updateReadStatusByMailRemoteIds(@Param("mailRemoteIds")
  List<Long> mailRemoteIds, @Param("userId")
  String userId, @Param("readStatus")
  boolean readStatus, @Param("folder")
  String folder);

  /**
   * Bulk starred-flag companion of {@link #updateReadStatusByMailRemoteIds}, and the
   * same shape on purpose: one statement for any number of messages, guarded so rows
   * already carrying the target value are not rewritten. Used by both the sync
   * reconcile (server value wins) and the user toggle (optimistic local write).
   *
   * @param mailRemoteIds the IMAP UIDs to update
   * @param userId the mailbox owner
   * @param starred the target starred value
   * @param folder the folder discriminator scoping the UIDs
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.starred = :starred WHERE email.mailRemoteId IN :mailRemoteIds AND email.userId = :userId AND email.folder = :folder AND (email.starred IS NULL OR email.starred <> :starred)")
  void updateStarredStatusByMailRemoteIds(@Param("mailRemoteIds")
  List<Long> mailRemoteIds, @Param("userId")
  String userId, @Param("starred")
  boolean starred, @Param("folder")
  String folder);

  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.recent = false WHERE email.mailRemoteId = :mailRemoteId AND email.userId = :userId AND email.folder = :folder")
  void markEmailAsNotRecent(@Param("mailRemoteId")
  Long mailRemoteId, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * Bulk companion of {@link #markEmailAsNotRecent}: clears the recent flag of all
   * the given messages in ONE statement. The sync used to issue the single-row
   * version once per already-known message — 5000 statements per routine sync on a
   * 5000-message cache, almost all of them writing nothing. The caller passes only
   * the rows whose flag is actually set, so a steady-state sync issues no statement
   * at all.
   *
   * @param mailRemoteIds the IMAP UIDs whose recent flag must be cleared
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.recent = false WHERE email.mailRemoteId IN :mailRemoteIds AND email.userId = :userId AND email.folder = :folder")
  void markEmailsAsNotRecent(@Param("mailRemoteIds")
  List<Long> mailRemoteIds, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The light per-folder view the sync reconcile runs on: row id, IMAP UID,
   * threading state and the flags — WITHOUT the body CLOB and without the
   * attachments join. The sync used to load the full entities through
   * {@link #findByUserIdAndFolderWithAttachments}: at 5000 cached messages that
   * dragged 5000 bodies out of the database every routine sync just to compare
   * UIDs and flags. Ordered newest-first because cleanupObsoleteEmails trims the
   * cache overflow off the END of the list, exactly as the full query did. The
   * starred flag rides in this projection because the reconcile diffs it exactly
   * like the read flag; loading it any other way would mean a second per-folder
   * query every sync.
   * <p>
   * The two draft columns ride along for the same "the sync itself needs them"
   * reason. The state is what tells a draft the user is still writing from a
   * message the server no longer has — the two look identical from the UID alone.
   * The local id joined it when the Drafts folder started syncing: a draft whose
   * server copy vanished has to be put back to a state that will re-upload, and
   * every write to a draft is addressed by its local id (never by its row id or
   * its UID, both of which move under a draft), so without it here the reconcile
   * would have to re-read every draft row in full just to learn the handle.
   *
   * <p>
   * The read-receipt request and its answer joined it with EXO-90435: the reconcile
   * mirrors the server's {@code $MDNSent} keyword onto the rows still pending, and
   * without them here it could only write to every row carrying the keyword on every
   * sync, forever.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return rows of {@code [id, mailRemoteId, threadId, threadIndexRoot, read,
   *         recent, starred, draftState, draftLocalId, readReceiptRequested,
   *         readReceiptState, sender]}, newest first
   */
  @Query("SELECT email.id, email.mailRemoteId, email.threadId, email.threadIndexRoot, email.read, email.recent, email.starred, email.draftState, email.draftLocalId, email.readReceiptRequested, email.readReceiptState, email.sender FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder ORDER BY email.receivedDate DESC")
  List<Object[]> findSyncViewByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * A draft by the composer's own handle on it. Returns a list rather than a single
   * row on purpose: the local id is not a database-level unique key (it is null on
   * every non-draft row, and vendors disagree about whether repeated nulls collide
   * in a unique index), so the query must not be the thing that throws when the
   * unexpected happens. The caller takes the first and the save path's per-draft
   * lock is what actually keeps there being only one.
   * <p>
   * It fetches the attachments, like every other query that returns whole rows the
   * REST layer will answer with, and for the same reason: the platform sets
   * {@code spring.jpa.open-in-view=false}, so a collection left uninitialised inside
   * the transaction cannot be initialised at all by the time the row is serialised.
   * Every caller of this query hands what it read to a mapper that reads the
   * attachments ({@code EmailBoxStorage#fromEntity} with {@code withAttachments}),
   * so leaving the join out made every draft read fail with "no Session" rather than
   * merely being slow. Drafts carry no attachments today — that is a separate,
   * deliberate gap — but the collection is still TOUCHED, and touching an empty lazy
   * bag outside a session throws exactly as touching a full one does.
   * <p>
   * This paragraph once claimed the same join fixed the draft SAVES too, and it did
   * not: the join initialises the collection of the instance returned HERE, while the
   * writers were mapping their answer from what {@code save} returned — a different,
   * managed instance out of a merge, carrying an uninitialised proxy, in a session
   * that closes with the write. The join is necessary and was never sufficient; what
   * makes the writes work is that they now map from this instance. See
   * {@code EmailBoxStorage#saveDraftRow}.
   * <p>
   * Scoped to a folder, always
   * {@link org.exoplatform.emailConnector.model.MailFolder#DRAFTS}, since Trash
   * started being cached. A local id is not the name of a row, it is the composer's
   * handle on a DRAFT, and the two stopped being the same thing the moment a
   * discarded draft could exist as a TRASH row still carrying its id: unscoped, this
   * query would hand that row back to every caller below — the composer would reopen
   * a draft the user threw away, an autosave would write text into the bin, and a
   * send would transmit from a row nothing shows.
   * <p>
   * The alternative was to clear {@code DRAFT_LOCAL_ID} when a row is cached into
   * Trash, and it was rejected: it destroys the only handle the draft ever had (so a
   * restore could never put it back under it), it fixes only the rows THIS code
   * writes, and it would have to be remembered by every future writer of a TRASH row.
   * A predicate on the one query every draft read already goes through cannot be
   * forgotten by code that does not exist yet.
   * <p>
   * Every caller means DRAFTS — there is no read of a draft by local id that should
   * be given a different answer — so the folder is passed by the storage layer as a
   * constant, exactly as the TRASH exclusions are.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param folder the folder to look in, always {@code MailFolder.DRAFTS}
   * @return the matching rows with their attachments, normally exactly one, never
   *         null
   */
  @Query("SELECT email FROM EmailBoxEntity email LEFT JOIN FETCH email.attachments WHERE email.userId = :userId AND email.draftLocalId = :draftLocalId AND email.folder = :folder")
  List<EmailBoxEntity> findByUserIdAndDraftLocalIdWithAttachments(@Param("userId")
  String userId, @Param("draftLocalId")
  String draftLocalId, @Param("folder")
  String folder);

  /**
   * The user's cached rows carrying a given Message-ID, newest first. Its one
   * reader wants the {@code References} chain off the first of them, so a reply can
   * extend its parent's chain instead of replacing it.
   * <p>
   * Deliberately unscoped by folder, TRASH included. What is read here is a header
   * chain, not a message: nothing of the row reaches a screen, and a parent the user
   * has since deleted addressed its conversation exactly as it did before they
   * deleted it. Excluding Trash would mean a reply written after the parent was
   * thrown away silently starts a new chain — the conversation splitting in the
   * recipient's mail client as a side effect of housekeeping in ours.
   *
   * @param mailHeaderId the Message-ID to look for
   * @param userId the mailbox owner
   * @return the matching rows, newest first
   */
  @Query("SELECT email FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId ORDER BY email.receivedDate DESC")
  List<EmailBoxEntity> findByMailHeaderIdAndUserId(@Param("mailHeaderId")
  String mailHeaderId, @Param("userId")
  String userId);

  /**
   * Every {@code Message-ID} a conversation holds, across every folder, TRASH
   * INCLUDED — the answer to "do we already have this message", as opposed to "may
   * this message be shown".
   * <p>
   * It exists because those two questions stopped having the same answer, and the
   * reader is now the wrong one to ask the first. Thread completion asks what the
   * conversation already holds so it can go and fetch what it does not, and it used
   * to build that set from {@link #findByUserIdAndThreadIdWithAttachments} — which
   * excludes Trash. A message the user deleted therefore stopped counting as held,
   * became a "missing ancestor", and was pulled back out of the provider's
   * {@code \All} superset and cached under
   * {@link org.exoplatform.emailConnector.model.MailFolder#ALL_MAIL}: a folder no
   * exclusion covers, so the deleted message reappeared in the reader — resurrected
   * by the very act of opening the conversation it was deleted from.
   * <p>
   * The fix is this query and not a weaker exclusion on the reader. The reader's job
   * is to show a conversation and a deleted message is not part of it; what needed to
   * change is that the completion stops using a DISPLAY read as an INVENTORY.
   * Ids only — nothing this returns is ever rendered.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return the Message-IDs of every cached row of that conversation, Trash included
   */
  @Query("SELECT email.mailHeaderId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId = :threadId AND email.mailHeaderId IS NOT NULL")
  List<String> findMailHeaderIdsByUserIdAndThreadId(@Param("userId")
  String userId, @Param("threadId")
  String threadId);

  /**
   * How many cached messages of a folder carry a given Message-ID. A count rather
   * than {@link #findByMailHeaderIdAndUserId} filtered in Java: the one caller only
   * asks "does this exist", and the full lookup drags the body CLOB of every
   * matching row through the persistence layer to answer a yes/no.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the Message-ID to look for
   * @param folder the folder discriminator to look in
   * @return the number of matching cached rows
   */
  @Query("SELECT COUNT(email.id) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.folder = :folder")
  long countByMailHeaderIdAndUserIdAndFolder(@Param("mailHeaderId")
  String mailHeaderId, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The ids of a folder's cached rows carrying a given Message-ID -- the count above,
   * for the one caller that goes on to delete what it counted: the undo of a move,
   * taking a message back out of a folder that may already have been checked and hold
   * a row for it. Ids rather than rows for the count's own reason: nothing of a row
   * about to be deleted needs to cross the persistence layer, least of all its body.
   *
   * @param mailHeaderId the Message-ID to look for
   * @param userId the mailbox owner
   * @param folder the folder discriminator to look in
   * @return the matching row ids
   */
  @Query("SELECT email.id FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.folder = :folder")
  List<Long> findIdsByMailHeaderIdAndUserIdAndFolder(@Param("mailHeaderId")
  String mailHeaderId, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The UIDs of a folder's cached rows carrying a given Message-ID: what the undo of a
   * move reads to find, at its UID, a message the server's search misses, once the
   * folder has been re-read since the move. UIDs only, for the reason the id lookup
   * above gives: nothing else of the row is needed.
   *
   * @param mailHeaderId the Message-ID to look for
   * @param userId the mailbox owner
   * @param folder the folder discriminator to look in
   * @return the UIDs of the matching rows that carry one
   */
  @Query("SELECT email.mailRemoteId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId"
      + " AND email.folder = :folder AND email.mailRemoteId IS NOT NULL")
  List<Long> findUidsByMailHeaderIdAndUserIdAndFolder(@Param("mailHeaderId")
  String mailHeaderId, @Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * Cuts a draft's row loose from the copy it had on the mail server: the state
   * goes back to {@link org.exoplatform.emailConnector.model.DraftState#LOCAL_ONLY}
   * and the UID is cleared. Used by the Drafts sync when the copy this row pointed
   * at is no longer on the server — another mail client deleted it — while the row
   * still carries text that never reached it.
   * <p>
   * Clearing the UID is not tidiness. It is what stops the next upload from
   * flagging a stranger's message for deletion: IMAP UIDs are unique within one
   * UIDVALIDITY, and a folder that changed its UIDVALIDITY (a rebuilt mailbox) is
   * seen from here as every UID having vanished at once — precisely this case, at
   * which point the remembered numbers mean nothing at all.
   * <p>
   * Neither the revision nor the text is touched: the row's words are unchanged,
   * only where they also live.
   *
   * The state is bound as a parameter rather than written as a JPQL enum literal:
   * the value is always {@code LOCAL_ONLY} (the storage layer is what says so), and
   * a bound parameter goes through the same enum conversion as every other write to
   * this column instead of relying on how a given dialect renders a literal.
   *
   * Scoped to {@link org.exoplatform.emailConnector.model.MailFolder#DRAFTS} for the
   * reason {@link #findByUserIdAndDraftLocalIdWithAttachments} gives: a local id
   * names a draft, not a row, and a discarded draft can exist as a TRASH row still
   * carrying it. Unscoped, this write would put such a row into
   * {@code LOCAL_ONLY} — which {@code EmailBoxService#isProtectedDraft} treats as
   * unsent words to be preserved, exempting the row from the cleanup and the window
   * trim, so a deleted message would sit in the cache forever.
   *
   * @param userId the mailbox owner
   * @param draftLocalId the composer's handle on the draft
   * @param draftState the state to put the row back to
   * @param folder the folder to write in, always {@code MailFolder.DRAFTS}
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.draftState = :draftState, email.mailRemoteId = null WHERE email.userId = :userId AND email.draftLocalId = :draftLocalId AND email.folder = :folder")
  void detachDraftFromServerCopy(@Param("userId")
  String userId, @Param("draftLocalId")
  String draftLocalId, @Param("draftState")
  DraftState draftState, @Param("folder")
  String folder);

  /**
   * The distinct conversations of the cached messages carrying any of the given
   * Message-IDs — the forward half of thread resolution.
   * <p>
   * One of four queries (with
   * {@link #findDistinctThreadIdsByThreadIndexRoot},
   * {@link #findThreadReferenceChainsByUserId} and
   * {@link #findThreadIdsOrderedByAge}) that answer a single question: which
   * conversation does this message belong to. All four are deliberately unscoped by
   * folder, TRASH included, and the reason is the same for each — they resolve
   * IDENTITY, never content. Not one row they touch is rendered anywhere; what they
   * produce is a thread id.
   * <p>
   * Excluding Trash here would not hide anything (the reader and the summaries
   * already do that, which is what makes leaving it in safe); it would break the
   * conversation. A trashed message that stops being seen by the resolution stops
   * being merged with its siblings, so it keeps a thread id nobody else shares — and
   * comes back, on a restore or a re-sync, as a conversation of one, sitting beside
   * the conversation it has always belonged to. The exclusions and the identity
   * machinery are answering different questions and must not be given the same
   * answer.
   *
   * @param userId the mailbox owner
   * @param mailHeaderIds the Message-IDs the new message points back at
   * @return the distinct thread ids of the cached messages carrying them
   */
  @Query("SELECT DISTINCT email.threadId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId IN :mailHeaderIds AND email.threadId IS NOT NULL")
  List<String> findDistinctThreadIdsByMailHeaderIds(@Param("userId")
  String userId, @Param("mailHeaderIds")
  List<String> mailHeaderIds);

  /**
   * One row per conversation: how many messages it holds, and how many of them are
   * drafts. The list shows both — the count next to the participants, and a "Draft"
   * marker when the conversation carries a reply the user never sent.
   * <p>
   * They are ONE query on purpose. The list is built from the cached rows of a
   * single folder and drafts live under {@code DRAFTS}, so an inbox listing never
   * sees the draft it has to report; the alternative to reading it here is a lookup
   * per visible row, which is an N+1 over the whole page. This aggregate already
   * had to run for the count, and carrying the draft out of the same {@code GROUP
   * BY} costs nothing beyond one more projected column.
   * <p>
   * The count is DISTINCT by Message-ID, matching the reader, which shows the same
   * message once even when it is cached in several folders (INBOX and ALL_MAIL, or
   * a draft and the SENT copy it turned into — a sent draft goes out under the
   * Message-ID it minted at its first save, so for as long as both rows exist they
   * are two rows for one message). A raw row count would over-report by exactly
   * those duplicates.
   * <p>
   * Two details of the DISTINCT expression are load-bearing:
   * <ul>
   * <li>It falls back to the draft's local id, because a draft written in ANOTHER
   * mail client may reach us with no Message-ID at all — half-written mail
   * legitimately has none, and {@code createDraftFromServerMessage} stores what the
   * server gave it. {@code COUNT(DISTINCT)} ignores nulls, so without the fallback
   * such a draft would be reported by the flag and left out of the number beside
   * it. The local id is a UUID minted here and can never collide with a
   * Message-ID.</li>
   * <li>The {@code MAIL_HEADER_ID IS NOT NULL} predicate that used to sit in the
   * WHERE clause is gone, and it has to be: it would have dropped that same
   * header-less draft out of the aggregate before either column saw it. Removing it
   * changes nothing else — {@code COUNT(DISTINCT)} was already ignoring nulls, so
   * every conversation that has at least one message with a Message-ID reports the
   * number it reported before, and a conversation of nothing but header-less mail
   * goes from being absent to reporting 0, which the client already treats the same
   * way (it falls back to what it can see in the folder).</li>
   * </ul>
   * The draft column is a count rather than a boolean because JPQL has no boolean
   * aggregate; the caller reads it as "more than none".
   * <p>
   * The hidden folders are left out of the aggregate, always
   * {@link org.exoplatform.emailConnector.model.MailFolder#HIDDEN_FOLDERS}, and they
   * are left out of BOTH columns because they have to be: a conversation whose fourth message
   * the user deleted holds three, and the number beside the participants is the one
   * place that would keep insisting on four with nothing on screen to account for
   * it. The draft column follows the same rule for a sharper reason — a draft the
   * user discarded is in Trash, and a discarded draft that still made the
   * conversation say "Draft" would advertise unfinished words that no longer exist.
   * See {@link #findByUserIdAndThreadIdWithAttachments} for why the exclusion is a
   * parameter.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders to leave out, always
   *          {@code MailFolder.HIDDEN_FOLDERS}
   * @return rows of {@code [threadId, messageCount, draftCount]}, one per
   *         conversation
   */
  @Query("SELECT email.threadId, COUNT(DISTINCT COALESCE(email.mailHeaderId, email.draftLocalId)), SUM(CASE WHEN email.draftLocalId IS NULL THEN 0 ELSE 1 END) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IS NOT NULL AND email.folder NOT IN :excludedFolders GROUP BY email.threadId")
  List<Object[]> summarizeThreadsByUserId(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders);

  /**
   * {@link #summarizeThreadsByUserId}, over the named folders only -- the conversations
   * of a mailbox somebody shared with the user, counted within that mailbox and never
   * with the user's own copies or drafts (EXO-90557).
   *
   * @param userId the mirror's owner -- for a shared mailbox, the delegate
   * @param folders the folders to count, the shared mailbox's {@code CUSTOM:<id>} keys
   * @return rows of {@code [threadId, messageCount, draftCount]}, one per conversation
   */
  @Query("SELECT email.threadId, COUNT(DISTINCT COALESCE(email.mailHeaderId, email.draftLocalId)), SUM(CASE WHEN email.draftLocalId IS NULL THEN 0 ELSE 1 END) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IS NOT NULL AND email.folder IN :folders GROUP BY email.threadId")
  List<Object[]> summarizeThreadsByUserIdInFolders(@Param("userId")
  String userId, @Param("folders")
  List<String> folders);

  /**
   * {@link #summarizeThreadsByUserId} over some conversations only: what a list of
   * search hits or of the "Suggestions" view counts its mails' conversations by
   * (EXO-90882), so a search does not aggregate the whole mailbox to read a page of
   * them. Never called with an empty list of thread ids -- an empty {@code IN} is not
   * valid SQL everywhere.
   *
   * @param userId the mailbox owner
   * @param threadIds the conversations, not empty
   * @param excludedFolders the folders to leave out, the hidden ones at least
   * @return rows of {@code [threadId, messageCount, draftCount]}, one per conversation
   *         found
   */
  @Query("SELECT email.threadId, COUNT(DISTINCT COALESCE(email.mailHeaderId, email.draftLocalId)), SUM(CASE WHEN email.draftLocalId IS NULL THEN 0 ELSE 1 END) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IN :threadIds AND email.folder NOT IN :excludedFolders GROUP BY email.threadId")
  List<Object[]> summarizeThreadsByUserIdAndThreadIds(@Param("userId")
  String userId, @Param("threadIds")
  Collection<String> threadIds, @Param("excludedFolders")
  Collection<String> excludedFolders);

  /**
   * {@link #summarizeThreadsByUserIdInFolders} over some conversations only, for the
   * same lists (EXO-90882). Never called with an empty list.
   *
   * @param userId the mirror's owner -- for a shared mailbox, the delegate
   * @param threadIds the conversations, not empty
   * @param folders the folders to count, the shared mailbox's {@code CUSTOM:<id>} keys
   * @return rows of {@code [threadId, messageCount, draftCount]}, one per conversation
   *         found
   */
  @Query("SELECT email.threadId, COUNT(DISTINCT COALESCE(email.mailHeaderId, email.draftLocalId)), SUM(CASE WHEN email.draftLocalId IS NULL THEN 0 ELSE 1 END) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IN :threadIds AND email.folder IN :folders GROUP BY email.threadId")
  List<Object[]> summarizeThreadsByUserIdAndThreadIdsInFolders(@Param("userId")
  String userId, @Param("threadIds")
  Collection<String> threadIds, @Param("folders")
  Collection<String> folders);

  /**
   * Who wrote the messages of each conversation that carries an unsent draft, with
   * the date each of them first appears in it.
   * <p>
   * This is what a DRAFT row is labelled with. A draft's own sender is the account
   * owner, always — so labelling the row with it named the user to themselves on
   * every draft they had, and never named the person the conversation is actually
   * with. The names have to come from the conversation, and a Drafts listing holds
   * DRAFTS rows and nothing else, so they cannot be read off the list any more than
   * the draft flag could: the conversation's other messages are in INBOX, SENT or
   * ARCHIVE.
   * <p>
   * Restricted to draft-carrying conversations by the subquery, and that restriction
   * is the reason this is affordable rather than an optimisation on top of something
   * affordable. The listing is polled while a sync runs; an unrestricted version
   * would answer a row per (conversation, sender) pair of the whole cache — on a
   * 5000-message mailbox, thousands of rows serialised into every poll for a fact
   * only draft rows read. Restricted, a mailbox with no drafts gets no rows at all
   * and one with three drafts gets a handful. The invariant it buys and that the
   * caller depends on: {@code participants} is populated exactly for the
   * conversations {@code hasDraft} is true of, which is exactly the set of rows that
   * read it.
   * <p>
   * Drafts are excluded from the participant side ({@code draftLocalId IS NULL}) —
   * a message being written is not somebody the conversation is with, and its sender
   * is the owner the whole change exists to stop displaying.
   * <p>
   * It answers one row per (conversation, sender) pair rather than a concatenated
   * list because there is no portable aggregate for "join these strings"; the
   * grouping is what makes the row count the number of distinct senders instead of
   * the number of messages. {@code MIN(receivedDate)} rides along so the caller can
   * order the names by when each person first appears — a listing that re-orders its
   * own participant names between two polls is a flicker, and an ungrouped result
   * set has no order to rely on.
   *
   * The hidden folders are left out, always
   * {@link org.exoplatform.emailConnector.model.MailFolder#HIDDEN_FOLDERS}, and out
   * of BOTH halves of the query. On the participant side, because somebody whose only
   * message in the conversation the user deleted is no longer somebody the
   * conversation shows — the names have to match the messages the reader will
   * actually render. On the subquery side, because a DISCARDED draft is a TRASH row
   * carrying a draft local id: left in, it would keep electing its conversation into
   * the answer, and the caller's invariant (participants are populated exactly for
   * the conversations {@code hasDraft} is true of) would break in the one direction
   * that shows — names beside a row that no longer claims a draft. See
   * {@link #findByUserIdAndThreadIdWithAttachments} for why the exclusion is a
   * parameter.
   *
   * @param userId the mailbox owner
   * @param excludedFolders the folders to leave out, always
   *          {@code MailFolder.HIDDEN_FOLDERS}
   * @return rows of {@code [threadId, storedSender, firstSeenDate]}, one per
   *         (conversation, sender) pair of every conversation carrying a draft
   */
  @Query("SELECT participant.threadId, participant.sender, MIN(participant.receivedDate) FROM EmailBoxEntity participant WHERE participant.userId = :userId AND participant.threadId IS NOT NULL AND participant.draftLocalId IS NULL AND participant.folder NOT IN :excludedFolders AND participant.threadId IN (SELECT draft.threadId FROM EmailBoxEntity draft WHERE draft.userId = :userId AND draft.draftLocalId IS NOT NULL AND draft.threadId IS NOT NULL AND draft.folder NOT IN :excludedFolders) GROUP BY participant.threadId, participant.sender")
  List<Object[]> findDraftThreadParticipantsByUserId(@Param("userId")
  String userId, @Param("excludedFolders")
  List<String> excludedFolders);

  /**
   * Per-folder message counts, so the list's folder switch only offers folders that
   * actually have mail (e.g. no empty Archive tab on Gmail, which has no
   * {@code \Archive}).
   * <p>
   * Grouped by folder rather than scoped to any, so TRASH counts itself here as
   * every other folder does — deliberately, and it is the one place a TRASH row is
   * SUPPOSED to be visible outside a Trash listing. This is what will light the
   * Trash tab up when there is something in it and leave it out when there is not,
   * which is precisely the "browsable" half of the rule the exclusions enforce the
   * other half of.
   * <p>
   * The unread messages are counted in the same pass (EXO-90415): the full-screen
   * folder column shows the inbox's and the spam's, and one grouped read per listing
   * -- the drawer polls it every two seconds while a sync runs -- is cheaper than two.
   * {@code IS_READ} is in no index, so the read now visits the rows rather than the
   * (USER_ID, FOLDER, RECEIVED_DATE) index alone; the cached window bounds them. Unread
   * is the badge's own predicate ({@link #countUnreadByUserIdAndFolder}): a row with no
   * read flag counts as unread, so the two inbox figures agree by construction.
   *
   * @param userId the mailbox owner
   * @return rows of {@code [folder, messageCount, unreadCount]}, one per non-empty folder
   */
  @Query("SELECT email.folder, COUNT(email.id), SUM(CASE WHEN email.read IS NULL OR email.read = false THEN 1 ELSE 0 END) FROM EmailBoxEntity email WHERE email.userId = :userId GROUP BY email.folder")
  List<Object[]> countMessagesByFolder(@Param("userId")
  String userId);

  /**
   * The distinct conversations of the cached messages sharing an Exchange
   * Thread-Index conversation root — the same conversation even when the
   * {@code References} chain was broken by a subject change or an external forward.
   * <p>
   * Unscoped by folder, TRASH included, for the identity reason
   * {@link #findDistinctThreadIdsByMailHeaderIds} sets out in full.
   *
   * @param userId the mailbox owner
   * @param threadIndexRoot the conversation root GUID
   * @return the distinct thread ids sharing that root
   */
  @Query("SELECT DISTINCT email.threadId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadIndexRoot = :threadIndexRoot AND email.threadId IS NOT NULL")
  List<String> findDistinctThreadIdsByThreadIndexRoot(@Param("userId")
  String userId, @Param("threadIndexRoot")
  String threadIndexRoot);

  /**
   * The reference chains of the user's cached messages: each row's thread id with
   * its raw {@code References} and {@code In-Reply-To} headers. This feeds the
   * REVERSE thread lookup (which already-cached messages point AT a given
   * Message-ID — see {@code EmailBoxStorage#getThreadIdsReferencingMessageId}),
   * needed when a message is cached after the replies that reference it: the sync
   * drains prefetch slices in completion order, newest mail first, so a parent
   * routinely lands last. The substring matching itself deliberately happens in
   * Java, NOT here: {@code MAIL_REFERENCES} maps to CLOB on some dialects (verified
   * live on HSQLDB), where SQL string functions are unsupported — a
   * {@code LOCATE}-based version of this query threw
   * {@code SQLFeatureNotSupportedException} on the first live reset and aborted the
   * whole sync. Equality and null checks are all a CLOB column can be trusted with
   * across dialects. The result is bounded by the per-user cache cap
   * (a few hundred rows), and the chain-presence predicate keeps chainless
   * messages — most of a typical inbox — out of the transfer entirely. The
   * empty-string guard keeps backfill-pending rows (threading columns added after
   * their creation) out of the merge machinery.
   * <p>
   * Unscoped by folder, TRASH included, for the identity reason
   * {@link #findDistinctThreadIdsByMailHeaderIds} sets out in full: what crosses the
   * wire here is a pair of header chains, and a deleted message's chain still says
   * which conversation the message that references it belongs to.
   *
   * @param userId the mailbox owner
   * @return rows of {@code [threadId, mailReferences, inReplyTo]} for every cached
   *         message that has a thread id and at least one chain header
   */
  @Query("SELECT email.threadId, email.mailReferences, email.inReplyTo FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IS NOT NULL AND email.threadId <> '' AND (email.mailReferences IS NOT NULL OR email.inReplyTo IS NOT NULL)")
  List<Object[]> findThreadReferenceChainsByUserId(@Param("userId")
  String userId);

  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.threadIndexRoot = :threadIndexRoot WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId = :mailRemoteId")
  void updateThreadIndexRoot(@Param("userId")
  String userId, @Param("mailRemoteId")
  Long mailRemoteId, @Param("folder")
  String folder, @Param("threadIndexRoot")
  String threadIndexRoot);

  /**
   * Blanks the stored sender of one cached message whose server copy names no author
   * (EXO-93115): a row cached while the sender was read through {@code getFrom()} holds
   * the {@code Sender} of such a message. Guarded by the sender being set, so a row
   * pays this once and a row already blank is not written.
   *
   * @param userId the mailbox owner: only their own row is written
   * @param mailRemoteId the message's IMAP UID within its folder
   * @param folder the folder discriminator scoping the write
   * @return how many rows were written, 0 or 1
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.sender = '' WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId = :mailRemoteId AND email.sender IS NOT NULL AND email.sender <> ''")
  int blankSender(@Param("userId")
  String userId, @Param("mailRemoteId")
  Long mailRemoteId, @Param("folder")
  String folder);

  /**
   * The given thread ids repeated once per message, ordered by message date — the
   * caller takes the first to learn which conversation is oldest, the canonical id a
   * merge collapses the others into.
   * <p>
   * Unscoped by folder, TRASH included, for the identity reason
   * {@link #findDistinctThreadIdsByMailHeaderIds} sets out in full. A trashed
   * message is as old as it ever was, and letting it vote here keeps the canonical
   * id stable: the same conversation must not elect a different canonical id
   * depending on whether its oldest message has been deleted since.
   *
   * @param userId the mailbox owner
   * @param threadIds the candidate conversation ids
   * @return the ids, oldest message first
   */
  @Query("SELECT email.threadId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId IN :threadIds ORDER BY email.receivedDate ASC")
  List<String> findThreadIdsOrderedByAge(@Param("userId")
  String userId, @Param("threadIds")
  List<String> threadIds);

  /**
   * Of the given IMAP UIDs, the cached ones in a folder of one user, each with its
   * row's local id -- the (UID, id) pairs a search result list is decorated with, so a
   * hit found on the mail server names its mail by the key the agent tools take
   * (EXO-90555), in one IN statement for the whole page.
   * Scoped by owner and folder: a UID numbers a message within one folder only.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   * @param mailRemoteIds the candidate IMAP UIDs
   * @return {UID, id} pairs of the cached ones
   */
  @Query("SELECT email.mailRemoteId, email.id FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId IN :mailRemoteIds")
  List<Object[]> findCachedIdsByMailRemoteIds(@Param("userId")
  String userId, @Param("folder")
  String folder, @Param("mailRemoteIds")
  List<Long> mailRemoteIds);

  /**
   * Every message of one user's folder that eXo holds with its IMAP UID, as (UID, id)
   * pairs: what a server search narrowed to categories starts from (EXO-90888), the
   * categories being eXo's links on these rows. A draft not yet on the server has no
   * UID and is left out. A projection: no body, recipient or attachment is read.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return {UID, id} pairs of the folder's cached messages
   */
  @Query("SELECT email.mailRemoteId, email.id FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId IS NOT NULL")
  List<Object[]> findCachedIdsByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The identity of a conversation's real mail, newest first — what a stored summary
   * is checked against to decide whether it still describes the conversation.
   * <p>
   * DRAFTS ARE EXCLUDED, and that is the point of the query rather than a filter on
   * it. A draft is re-dated and re-saved on every keystroke, so a fingerprint that
   * counted it would go stale between two words; and an unsent reply is precisely the
   * thing a summary must not describe back to the person still writing it.
   * <p>
   * The four columns and no body: this runs on every read of a summary, and dragging
   * the CLOB of a whole conversation through the persistence layer to compare a UID
   * is the mistake {@link #findSyncViewByUserIdAndFolder} was written to undo.
   * {@code MAIL_HEADER_ID} rides along because the count has to be DISTINCT by
   * Message-ID exactly as {@link #summarizeThreadsByUserId} is — the same message is
   * cached once per folder, and a raw row count would report a conversation as having
   * grown when thread completion merely cached a copy of it in ALL_MAIL.
   * <p>
   * The order is by date AND THEN by UID, which a single-column ordering would leave
   * to chance: two messages of one conversation routinely share a received date (a
   * mail and its own copy in another folder, or a bulk send), and "the newest message"
   * has to be the same message on two consecutive reads or the summary flickers
   * between stale and fresh without a single mail arriving.
   *
   * @param userId the mailbox owner
   * @param threadId the conversation id
   * @return rows of {@code [folder, mailRemoteId, mailHeaderId]}, newest first
   */
  @Query("SELECT email.folder, email.mailRemoteId, email.mailHeaderId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.threadId = :threadId AND email.draftLocalId IS NULL ORDER BY email.receivedDate DESC, email.mailRemoteId DESC")
  List<Object[]> findThreadFingerprintRows(@Param("userId")
  String userId, @Param("threadId")
  String threadId);

  /**
   * Collapses several conversations into one: every row carrying one of the given
   * thread ids is re-pointed at the canonical one.
   * <p>
   * Unscoped by folder, TRASH included, and here the totality is not merely safe but
   * REQUIRED. This is the write half of the identity machinery
   * {@link #findDistinctThreadIdsByMailHeaderIds} describes: a merge that skipped
   * Trash would leave the trashed rows behind on a thread id no live row shares any
   * more — a dangling conversation that reappears whole, and separate, the moment
   * one of those rows is restored or re-synced. The rows are re-labelled, never
   * shown; the exclusions on the read side are what keep them out of sight.
   *
   * @param userId the mailbox owner
   * @param canonicalThreadId the conversation id to keep
   * @param threadIds the conversation ids to fold into it
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.threadId = :canonicalThreadId WHERE email.userId = :userId AND email.threadId IN :threadIds")
  void mergeThreads(@Param("userId")
  String userId, @Param("canonicalThreadId")
  String canonicalThreadId, @Param("threadIds")
  List<String> threadIds);

  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.threadId = :threadId, email.inReplyTo = :inReplyTo, email.mailReferences = :mailReferences, email.threadIndexRoot = :threadIndexRoot WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId = :mailRemoteId")
  void updateThreadInfo(@Param("userId")
  String userId, @Param("mailRemoteId")
  Long mailRemoteId, @Param("threadId")
  String threadId, @Param("inReplyTo")
  String inReplyTo, @Param("mailReferences")
  String mailReferences, @Param("folder")
  String folder, @Param("threadIndexRoot")
  String threadIndexRoot);

  /**
   * The light per-folder view contact collection reads: sender, recipients, the
   * distribution headers that tell a human correspondent from a robot, and the
   * received date — WITHOUT the body CLOB and without the attachments join, the
   * same discipline as {@link #findSyncViewByUserIdAndFolder}. Collection runs
   * after every sync group and over the whole cache at backfill, so dragging
   * bodies through the persistence layer here would tax every routine sync for
   * columns nobody reads.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return rows of {@code [sender, to, cc, autoSubmitted, hasListId, hasListPost,
   *         hasListUnsubscribe, originalSender, receivedDate]}
   */
  @Query("SELECT email.sender, email.to, email.cc, email.autoSubmitted, email.hasListId, email.hasListPost, email.hasListUnsubscribe, email.originalSender, email.receivedDate FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder")
  List<Object[]> findContactSourceRowsByUserIdAndFolder(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * The {@link #findContactSourceRowsByUserIdAndFolder} view restricted to the
   * given IMAP UIDs — the per-sync-group variant, one IN query for the whole
   * group rather than a per-message statement.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   * @param mailRemoteIds the IMAP UIDs of the group
   * @return rows of {@code [sender, to, cc, autoSubmitted, hasListId, hasListPost,
   *         hasListUnsubscribe, originalSender, receivedDate]}
   */
  @Query("SELECT email.sender, email.to, email.cc, email.autoSubmitted, email.hasListId, email.hasListPost, email.hasListUnsubscribe, email.originalSender, email.receivedDate FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId IN :mailRemoteIds")
  List<Object[]> findContactSourceRowsByUserIdAndFolderAndUids(@Param("userId")
  String userId, @Param("folder")
  String folder, @Param("mailRemoteIds")
  List<Long> mailRemoteIds);

  /**
   * The UIDs cached in one folder of a mailbox strictly between two bounds, newest
   * (highest) first, bounded by the page: what a consumer working through the new
   * mail of a folder in slices reads, one slice at a time.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @param aboveUid the exclusive lower bound
   * @param belowUid the exclusive upper bound
   * @param pageable the bound; required
   * @return the UIDs, highest first
   */
  @Query("SELECT DISTINCT email.mailRemoteId FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder"
      + " AND email.mailRemoteId > :aboveUid AND email.mailRemoteId < :belowUid ORDER BY email.mailRemoteId DESC")
  List<Long> findUidsBetween(@Param("userId")
  String userId, @Param("folder")
  String folder, @Param("aboveUid")
  long aboveUid, @Param("belowUid")
  long belowUid, Pageable pageable);

  /**
   * The highest UID cached in one folder of a mailbox.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator
   * @return the highest UID, or null when the folder has no cached row
   */
  @Query("SELECT MAX(email.mailRemoteId) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder = :folder")
  Long findMaxUid(@Param("userId")
  String userId, @Param("folder")
  String folder);

  /**
   * How many cached copies of one message already carry an answer to its read-receipt
   * request. Asked before {@link #claimReadReceiptByMailHeaderId}, rather than folded
   * into it as a sub-select, because MySQL refuses an UPDATE whose sub-query reads the
   * table being updated (error 1093).
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the message's Message-ID
   * @return the number of answered copies
   */
  @Query("SELECT COUNT(email.id) FROM EmailBoxEntity email WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.readReceiptState IS NOT NULL")
  long countAnsweredReadReceiptsByMailHeaderId(@Param("userId")
  String userId, @Param("mailHeaderId")
  String mailHeaderId);

  /**
   * Answers a read-receipt request on every pending cached copy of one message: the
   * claim that makes a receipt go out at most once. A message is cached once per
   * folder it is in (Inbox and Gmail's All Mail, a moved copy...), and it is one
   * message to its sender, so all of them move together. Two concurrent claims cannot
   * both win: the second one's UPDATE re-reads {@code READ_RECEIPT_STATE IS NULL}
   * under the first one's row locks and claims nothing.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the message's Message-ID
   * @param state the answer
   * @return the number of rows claimed; 0 means the request was already answered
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = :state WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.readReceiptState IS NULL")
  int claimReadReceiptByMailHeaderId(@Param("userId")
  String userId, @Param("mailHeaderId")
  String mailHeaderId, @Param("state")
  ReadReceiptState state);

  /**
   * The same claim for a row that carries no Message-ID, which can only be addressed
   * by its own id.
   *
   * @param userId the mailbox owner
   * @param id the row's technical id
   * @param state the answer
   * @return 1 when claimed, 0 when already answered
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = :state WHERE email.userId = :userId AND email.id = :id AND email.readReceiptState IS NULL")
  int claimReadReceiptById(@Param("userId")
  String userId, @Param("id")
  long id, @Param("state")
  ReadReceiptState state);

  /**
   * Gives a claim back, when the receipt it was taken for could not leave at all:
   * only the rows still carrying that very claim are touched, so an answer written
   * since (by the sync mirroring another client's) is never erased.
   *
   * @param userId the mailbox owner
   * @param mailHeaderId the message's Message-ID
   * @param state the claim being given back
   * @return the number of rows released
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = NULL WHERE email.userId = :userId AND email.mailHeaderId = :mailHeaderId AND email.readReceiptState = :state")
  int releaseReadReceiptByMailHeaderId(@Param("userId")
  String userId, @Param("mailHeaderId")
  String mailHeaderId, @Param("state")
  ReadReceiptState state);

  /**
   * {@link #releaseReadReceiptByMailHeaderId} for a row without a Message-ID.
   *
   * @param userId the mailbox owner
   * @param id the row's technical id
   * @param state the claim being given back
   * @return 1 when released
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = NULL WHERE email.userId = :userId AND email.id = :id AND email.readReceiptState = :state")
  int releaseReadReceiptById(@Param("userId")
  String userId, @Param("id")
  long id, @Param("state")
  ReadReceiptState state);

  /**
   * Mirrors the server's {@code $MDNSent} keyword: the pending requests among the
   * given messages of one folder are recorded as answered, because another client (or
   * this one, before a reset) answered them. Only requested, pending rows move, so
   * the statement is a no-op on everything the sync has already mirrored.
   *
   * @param userId the mailbox owner
   * @param folder the folder discriminator scoping the UIDs
   * @param mailRemoteIds the UIDs carrying the keyword
   * @param state the state to record
   * @return the number of rows updated
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = :state WHERE email.userId = :userId AND email.folder = :folder AND email.mailRemoteId IN :mailRemoteIds AND email.readReceiptRequested = true AND email.readReceiptState IS NULL")
  int markReadReceiptsAnswered(@Param("userId")
  String userId, @Param("folder")
  String folder, @Param("mailRemoteIds")
  List<Long> mailRemoteIds, @Param("state")
  ReadReceiptState state);

  /**
   * The same mirror, carried to every other cached copy of the answered messages, by
   * their Message-ID: one message is one answer to its sender, wherever it is cached
   * (the Inbox copy and Gmail's All Mail copy share one request).
   *
   * @param userId the mailbox owner
   * @param mailHeaderIds the Message-IDs of the messages carrying the keyword
   * @param state the state to record
   * @return the number of rows updated
   */
  @Transactional
  @Modifying
  @Query("UPDATE EmailBoxEntity email SET email.readReceiptState = :state WHERE email.userId = :userId AND email.mailHeaderId IN :mailHeaderIds AND email.readReceiptRequested = true AND email.readReceiptState IS NULL")
  int markReadReceiptsAnsweredByMailHeaderIds(@Param("userId")
  String userId, @Param("mailHeaderIds")
  List<String> mailHeaderIds, @Param("state")
  ReadReceiptState state);

  /**
   * The folder keys of the custom and shared-mailbox folders a user's cache holds mail
   * under -- for the sweep that purges what no registered folder claims any more.
   *
   * @param userId the user
   * @return the distinct {@code CUSTOM:<id>} keys, never null
   */
  @Query("SELECT DISTINCT email.folder FROM EmailBoxEntity email WHERE email.userId = :userId AND email.folder LIKE 'CUSTOM:%'")
  List<String> findCustomFolderKeysByUserId(@Param("userId")
  String userId);
}
