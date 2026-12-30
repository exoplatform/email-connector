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
package org.exoplatform.emailConnector.model;

import java.util.Date;
import java.util.List;

import org.exoplatform.emailConnector.constant.MessageKind;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Email {

  private Long                 id;

  private Long                 mailRemoteId;

  private String               mailHeaderId;

  private String               userId;

  private String               userEmail;

  private String               subject;

  private EmailContent         content;

  private Date                 receivedDate;

  private EmailSender          sender;

  private boolean              read;

  private boolean              recent;

  private List<EmailRecipient> to;

  private List<EmailRecipient> cc;

  private List<EmailRecipient> bcc;

  private List<EmailRecipient> replyTo;

  private List<Long>           categoryIds;

  private List<EmailOutgoingAttachment> attachments;

  // The conversation this message belongs to; the client groups the flat list into
  // threads by this id. inReplyTo / mailReferences stay backend-only.
  private String               threadId;

  // Exposed, unlike mailReferences, and only because of drafts: resuming a draft
  // reply means putting the parent's Message-ID back into the composer, and until
  // sending a draft moves server-side this is the only way it gets there. Everything
  // else about a draft's threading stays where it was decided, on the server.
  private String               inReplyTo;

  @JsonIgnore
  private String               mailReferences;

  // The remote folder this message belongs to (INBOX / SENT / ARCHIVE). Exposed so
  // the client can scope the list to the inbox while the reader spans all folders.
  private String               folder;

  // The Exchange Thread-Index conversation-root GUID (hex), when the sender is an
  // Outlook/Exchange client. Threads sharing it are merged even when References is
  // broken. Backend-only.
  @JsonIgnore
  private String               threadIndexRoot;

  // The distribution headers, captured at sync time (they only exist on the live message, so
  // a consumer reading the cache cannot recompute them). Kept raw rather than pre-judged:
  // see EmailConnectorUtils#getMailType for how they combine. Backend-only.

  @JsonIgnore
  private boolean              autoSubmitted;

  @JsonIgnore
  private boolean              hasListId;

  @JsonIgnore
  private boolean              hasListPost;

  @JsonIgnore
  private boolean              hasListUnsubscribe;

  // The real author when a mailing list rewrote From to itself (X-Original-Sender), so a
  // consumer can judge who wrote a list message rather than the list it came through.
  // Backend-only.
  @JsonIgnore
  private String               originalSender;

  // Mirror of the IMAP \Flagged flag ("star"); the server copy is authoritative and the
  // sync reconcile keeps this in step with it. Exposed to the client so the list can
  // render the star. Declared last so the Lombok all-args constructor only grows a
  // trailing argument (existing positional call sites stay aligned).
  private boolean              starred;

  // The draft fields, null on every message that is not a draft. Appended after
  // starred for the reason starred itself gives: Lombok's all-args constructor
  // follows field order and createEmails calls it positionally.

  // The composer's stable handle on this draft — the id it saves, resumes and
  // discards by. Exposed to the client because it is the only id a draft has that
  // survives a save (the IMAP UID does not: see DraftState).
  private String               draftLocalId;

  // Where the draft stands against its copy on the server. Exposed so the composer
  // can tell the user their words are only here, which is the honest thing to say
  // when the account has no Drafts folder.
  private DraftState           draftState;

  // The local edit counter. Round-tripped through the client: the composer sends
  // back the revision it is editing, and a save carrying a revision the row has
  // already passed is dropped rather than applied.
  private Long                 draftRevision;

  // When the user last typed. The reader shows this, not receivedDate.
  private Date                 draftUpdatedDate;

  // The files this draft already carries, stored in the platform's file service and
  // read off its row. Backend-only, and set only on the send path: the composer's own
  // `attachments` above are the files added in THIS session, carried as commons upload
  // ids, and a draft resumed after a restart has none of those. Built as one message,
  // the two together are what the user sees on screen.
  @JsonIgnore
  private List<EmailAttachment> storedAttachments;

  // Whether this draft is scheduled to be sent at a date (EXO-90434), and then when, in
  // which zone it was chosen, and where its sending stands. A scheduled draft is shown
  // wherever it is shown -- in its conversation, read on its own -- but READ-ONLY: every
  // edit of it is refused until its schedule is cancelled. Set on reads, never stored on
  // the row: the schedule table is the only truth.
  private boolean              scheduled;

  private Long                 scheduledDate;

  private String               scheduledTimeZone;

  private ScheduledSendStatus  scheduledStatus;

  // Read receipts (EXO-90435, RFC 8098). Appended after the scheduling fields, and
  // set through their setters wherever a row is built: the positional constructor
  // only grows trailing arguments that its two call sites leave at their defaults.

  // Whether a read receipt is asked for: on a draft, the author's choice (sent with
  // the draft, kept by scheduled sends and resumed drafts); on a sent message, "I
  // asked"; on a received one, "they ask". In on send and draft save, out on reads.
  private boolean              readReceiptRequested;

  // Where a received message asks the receipt to go (its Disposition-Notification-To,
  // as the sender wrote it). Set by the sync only -- never taken from a payload.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private String               readReceiptTo;

  // How a received request was answered; null while it is pending. Backend-only:
  // what the reader needs from it is readReceiptPrompt.
  @JsonIgnore
  private ReadReceiptState     readReceiptState;

  // Whether the Return-Path of a received request named the very address the receipt
  // would go to -- the one proof the request comes from the sender's own mail system.
  // Only then may a receipt ever go out without asking. Backend-only.
  @JsonIgnore
  private boolean              readReceiptReturnPathMatch;

  // What the reader should do about the request, decided by ReadReceiptService for the
  // user reading it. Computed on the reads that feed the reader, never stored.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private ReadReceiptPrompt    readReceiptPrompt;

  // The answer this user gave to the request, SENT or IGNORED, so the message keeps
  // saying what they did once the banner is gone -- today, and when it is reopened next
  // year. Null while the request is pending, and on every message that never carried one.
  // Computed on the same reads as readReceiptPrompt and from the same two places the
  // prompt reads (the row, then the answer store that outlives it), never stored here:
  // readReceiptState is one cached copy's mirror of the answer, this is the answer.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private ReadReceiptState     readReceiptAnswer;

  // The one address a pending request would be answered to, parsed by the same
  // parser the receipt is sent with (ReadReceiptService.requestedAddresses), so
  // the banner shows the destination the server uses. Null when the prompt is
  // NONE. Computed on the reads that feed the reader, never stored.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private String               readReceiptAddress;

  // On a draft, the mailbox shared with its writer that it was written in (EXO-90595):
  // the share's delegation id, null for the writer's own mailbox. In on a draft's FIRST
  // save only, where the server resolves it against the writer's own shares, whatever
  // their status; ignored by every later save and by every send. Also written by the
  // import of a draft re-read from the server's Drafts folder (EXO-90598), resolved the
  // same way from the copy's private header, or -1 (EmailBoxService.
  // UNRESOLVED_DRAFT_MAILBOX) when that header named a mailbox that could not be
  // confirmed. Any id that does not resolve -- -1 included -- is read as a mailbox no
  // longer shared, and NEVER as the writer's own: no reader may map it to null, and the
  // column carries no foreign key on purpose. Out on every read of a draft, so the
  // composer resumes it in its own mailbox whatever the switcher shows.
  private Long                 sendDelegationId;

  // The mailbox named by sendDelegationId, as the Drafts listing shows it (EXO-90595):
  // its owner, and whether it is still shared. Set on that listing, never stored.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private DraftMailbox         sendMailbox;

  // On a draft of a mailbox shared with its writer, the name it is to go out in
  // (EXO-90584): NONE, ON_BEHALF or AS, as the composer's picker shows it. In on every save,
  // where the server normalises it and stores it with the revision -- blank leaves the
  // stored one as it is; out on every read of a draft, null when the draft never said.
  // Every send of the draft reads it from the row and checks the owner's consent again.
  private String               sendMode;

  // Who wrote a received message (EXO-91995): a mail server reporting a failed delivery,
  // an automatic reply, or a person. Set by the sync only, from the headers; null on a row
  // synced before it was decided, which says nothing rather than "normal".
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private MessageKind          messageKind;

  // On a bounce, the addresses that could not be reached, as the report names them.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  private List<String>         bouncedRecipients;

  // On the answer to a draft's save only (EXO-98514): true when the save was NOT written,
  // the draft having changed since the text it was made from was read -- by EVA, or in
  // another window. The rest of the answer is then the draft as it stands. The revision
  // cannot say it: two writers that read the same draft send the same one. Never stored,
  // and absent from every other read.
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private Boolean              changedElsewhere;
}
