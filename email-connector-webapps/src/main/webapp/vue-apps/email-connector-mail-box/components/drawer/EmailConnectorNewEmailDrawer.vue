<!--
Copyright (C) 2025 eXo Platform SAS.

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU Affero General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU Affero General Public License for more details.

You should have received a copy of the GNU Affero General Public License
along with this program. If not, see <http://www.gnu.org/licenses/>.
-->
<template>
  <pinneable-drawer
    id="newEmailDrawer"
    ref="newEmailDrawer"
    app-name="email"
    no-dock
    placement-disabled
    v-bind="containerFocusOff"
    @opened="focusFirstEmptyField"
    v-model="newEmailDrawer"
    right
    go-back-button
    allow-expand
    :confirm-close="scheduledChanged"
    :confirm-close-labels="{
      title: $t('emailConnector.mailBox.newEmail.drawer.scheduled.discard.title'),
      message: $t('emailConnector.mailBox.newEmail.drawer.scheduled.discard.message'),
      ok: $t('emailConnector.mailBox.newEmail.drawer.scheduled.discard.ok'),
      cancel: $t('emailConnector.mailBox.newEmail.drawer.scheduled.discard.cancel')
    }"
    @closed="close">
    <template #title>
      <span>
        {{ title }}
      </span>
    </template>
    <template v-if="newEmailDrawer" #content>
      <!-- A scheduled mail being edited (EXO-90434, Outlook's way): it stays scheduled
           while the composer is open, and says when it goes. -->
      <v-alert
        v-if="scheduledEdit"
        class="mx-4 mt-3 mb-0 scheduled-edit-banner"
        type="info"
        dense
        text>
        {{ scheduledEditBanner }}
      </v-alert>
      <!-- The draft was written by EVA, or in another window, while the user was writing in
           it (EXO-98514): neither text is dropped, the user chooses. -->
      <v-alert
        v-if="draftSession.conflict"
        class="mx-4 mt-3 mb-0 draft-changed-banner"
        type="info"
        dense
        text>
        <div class="d-flex align-center flex-wrap">
          <span class="me-2">{{ $t(choosingDraftText ? 'emailConnector.mailBox.newEmail.drawer.draft.changed'
            : 'emailConnector.mailBox.newEmail.drawer.draft.changed.reading') }}</span>
          <v-spacer />
          <template v-if="choosingDraftText">
            <v-btn
              class="btn me-2 draft-changed-keep-mine"
              small
              @click="keepMyText">
              {{ $t('emailConnector.mailBox.newEmail.drawer.draft.changed.keepMine') }}
            </v-btn>
            <v-btn
              ref="showNewText"
              class="btn draft-changed-show-new"
              small
              @click="switchDraftText">
              {{ $t('emailConnector.mailBox.newEmail.drawer.draft.changed.showNew') }}
            </v-btn>
          </template>
          <v-btn
            v-else
            ref="backToMyText"
            :disabled="loading || scheduling"
            class="btn draft-changed-back-to-mine"
            small
            @click="switchDraftText">
            {{ $t('emailConnector.mailBox.newEmail.drawer.draft.changed.backToMine') }}
          </v-btn>
        </div>
      </v-alert>
      <!-- A draft of a mailbox no longer shared with the user (EXO-90595): it cannot be
           sent from there, and the server never sends it from the user's own instead. -->
      <v-alert
        v-if="mailboxUnshared"
        class="mx-4 mt-3 mb-0 shared-mailbox-unshared-banner"
        type="warning"
        dense
        text>
        {{ mailboxUnsharedText }}
      </v-alert>
      <email-connector-new-email-shared-mailbox-notice
        v-if="sharedMailbox"
        :entry="sharedMailbox"
        :reply="sharedMailboxReply"
        :sent-copy="!!sharedMailbox.sentCopy"
        :copy-owner="ownerCopied"
        :owner-is-recipient="ownerInTo"
        :send-modes="identityModes"
        :send-mode="sendMode"
        @update:copy-owner="setOwnerCopied"
        @update:send-mode="setIdentity" />
      <!-- The owner's mail server refused a mail in their name (EXO-90583): nothing went
           out, the mail is still here, and one click sends it in the user's own name. -->
      <v-alert
        v-if="sendModeRefused"
        class="mx-4 mt-2 mb-0 send-mode-refused-banner"
        type="warning"
        dense
        text>
        <div class="d-flex align-center flex-wrap">
          <span class="me-2">{{ $t('emailConnector.mailBox.newEmail.drawer.send.sendModeRefused', { 0: sharedMailboxOwnerName }) }}</span>
          <v-btn
            :disabled="loading"
            class="btn send-as-self-button"
            small
            @click="sendAsSelf">
            {{ $t('emailConnector.mailBox.newEmail.drawer.send.sendAsSelf') }}
          </v-btn>
        </div>
      </v-alert>
      <email-connector-recipient-field
        ref="toField"
        v-model="to"
        class="mx-4"
        field-id="to"
        :label="$t('emailConnector.mailBox.newEmail.drawer.to.label')"
        :placeholder="$t('emailConnector.mailBox.newEmail.drawer.to.placeholder')"
        @pending="pendingTo = $event" />
      <v-divider />
      <div>
        <email-connector-recipient-field
          v-model="cc"
          class="mx-4"
          field-id="cc"
          :label="$t('emailConnector.mailBox.newEmail.drawer.cc.label')"
          :placeholder="$t('emailConnector.mailBox.newEmail.drawer.cc.placeholder')"
          @pending="pendingCc = $event" />
        <v-divider />
        <email-connector-recipient-field
          v-model="bcc"
          class="mx-4"
          field-id="bcc"
          :label="$t('emailConnector.mailBox.newEmail.drawer.bcc.label')"
          :placeholder="$t('emailConnector.mailBox.newEmail.drawer.bcc.placeholder')"
          @pending="pendingBcc = $event" />
        <v-divider />
      </div>
      <v-list-item class="pa-0 ms-1 me-4">
        <v-textarea
          v-model="email.subject"
          class="pt-0 textarea-no-border"
          autocomplete="subject"
          auto-grow
          rows="1"
          solo
          flat
          no-resize
          hide-details
          :placeholder="$t('emailConnector.mailBox.newEmail.drawer.subject.placeholder')" />
      </v-list-item>
      <v-divider />
      <!-- The quoted message's images, held back as the reader holds them back, with the
           reader's own notice and its button (EXO-93684). No "always show" here: that
           trusts a sender, which is the reader's to offer. -->
      <div
        v-if="quoteBannerContent"
        class="mx-4 mt-3 quote-remote-content-banner">
        <email-connector-security-banner
          :content="quoteBannerContent"
          :loading="quoteBannerLoading"
          @show-remote-content="loadQuoteRemoteContent" />
      </div>
      <div ref="editorWrapper" class="mx-4 mt-3 position-relative">
        <div
          v-if="draggingImage || storingImages"
          class="d-flex flex-column align-center justify-center position-absolute z-index-two rounded"
          style="inset: 0; pointer-events: none; border: 3px dashed var(--allPagesPrimaryColor, #578dc9); background-color: var(--allPagesBaseBackground, #fff); opacity: 0.92;">
          <v-progress-circular
            v-if="storingImages"
            indeterminate
            size="32"
            width="3"
            color="primary" />
          <v-icon
            v-else
            size="32"
            color="primary">
            fas fa-image
          </v-icon>
          <span class="text-subtitle-2 primary--text mt-2">
            {{ storingImages && $t('emailConnector.mailBox.newEmail.drawer.content.addingImage') || $t('emailConnector.mailBox.newEmail.drawer.content.dropImage') }}
          </span>
        </div>
        <rich-editor
          v-if="editorMaxHeight"
          ref="emailContent"
          v-model="email.content.body"
          :placeholder="$t('emailConnector.mailBox.newEmail.drawer.content.placeholder')"
          ck-editor-type="email"
          :auto-grow-max-height="editorMaxHeight"
          content-link-enabled
          :tag-enabled="false"
          disable-suggester
          hide-chars-count
          @ready="onEditorReady" />
      </div>
      <email-connector-new-email-drawer-attachments
        v-model="attachments"
        :active="newEmailDrawer"
        :persist="persistAttachment"
        :unpersist="unpersistAttachment"
        :draft-local-id="draftSession.localId" />
      <!-- The read receipt this mail asks for (EXO-90435), said where the user sees it
           before sending, and removable right here as well as from More options. -->
      <!-- Never in the owner's name (EXO-90583): the receipt would come back to them. -->
      <div
        v-if="readReceiptRequested && !inOwnersName"
        class="mx-4 mt-2 read-receipt-chip-row">
        <v-chip
          :aria-label="$t('emailConnector.mailBox.readReceipt.request.chip')"
          :close-label="$t('emailConnector.mailBox.readReceipt.request.remove')"
          class="read-receipt-chip"
          small
          close
          @click:close="readReceiptRequested = false">
          <v-icon size="12" class="me-2">fas fa-envelope-open-text</v-icon>
          {{ $t('emailConnector.mailBox.readReceipt.request.chip') }}
        </v-chip>
      </div>
    </template>
    <template #footer>
      <div class="d-flex align-center">
        <!-- Editing a scheduled mail, Discard throws the edits away, never the mail. -->
        <v-btn
          v-if="scheduledEdit"
          v-show="scheduledChanged"
          :disabled="loading"
          class="btn scheduled-edit-discard"
          text
          @click="discardScheduledChanges()">
          {{ $t('emailConnector.mailBox.newEmail.drawer.scheduled.discardChanges') }}
        </v-btn>
        <v-btn
          v-else-if="hasContent"
          :loading="discarding"
          @click="discardDraft()"
          class="btn"
          text>
          {{ $t('emailConnector.mailBox.newEmail.drawer.discard.label') }}
        </v-btn>
        <!-- One short line whatever the footer's width; the mailbox copy is an icon, not more words. -->
        <div
          v-if="draftStatusLabel && !scheduledEdit"
          class="d-flex align-center flex-shrink-1 overflow-hidden ms-2">
          <span class="text-caption text-sub-title text-no-wrap text-truncate">{{ draftStatusLabel }}</span>
          <v-tooltip v-if="draftSyncedToMailbox" top>
            <template #activator="{ on, attrs }">
              <v-icon
                :aria-label="$t('emailConnector.mailBox.newEmail.drawer.draft.savedOnServerHint')"
                size="14"
                class="text-sub-title flex-shrink-0 ms-1"
                role="img"
                v-bind="attrs"
                v-on="on">
                fas fa-cloud
              </v-icon>
            </template>
            <span>{{ $t('emailConnector.mailBox.newEmail.drawer.draft.savedOnServerHint') }}</span>
          </v-tooltip>
        </div>
        <v-spacer />
        <!-- More options (⋮), before Send (EXO-90435, PO option A): what the mail asks
             of its recipients rather than when it goes -- today, a read receipt, a
             checkable entry whose state the chip above the footer repeats. -->
        <!-- Its one option, the read receipt, is not asked in the owner's name (EXO-90583). -->
        <v-menu
          v-if="!inOwnersName"
          v-model="moreOptionsMenu"
          :close-on-content-click="false"
          offset-y
          top
          left>
          <template #activator="{ on, attrs }">
            <v-btn
              :aria-label="$t('emailConnector.mailBox.newEmail.drawer.moreOptions')"
              :title="$t('emailConnector.mailBox.newEmail.drawer.moreOptions')"
              :disabled="loading || scheduling"
              class="me-2 composer-more-options"
              icon
              v-bind="attrs"
              v-on="on">
              <v-icon size="18" class="icon-default-color">fas fa-ellipsis-v</v-icon>
            </v-btn>
          </template>
          <v-list
            class="pa-0"
            dense>
            <v-list-item
              :aria-checked="readReceiptRequested ? 'true' : 'false'"
              role="menuitemcheckbox"
              class="px-2 read-receipt-toggle"
              @click="readReceiptRequested = !readReceiptRequested">
              <v-list-item-icon class="me-2 my-auto">
                <v-icon size="16" :class="readReceiptRequested ? 'primary--text' : 'icon-default-color'">
                  {{ readReceiptRequested ? 'fas fa-check-square' : 'far fa-square' }}
                </v-icon>
              </v-list-item-icon>
              <v-list-item-title>
                {{ $t('emailConnector.mailBox.readReceipt.request.label') }}
              </v-list-item-title>
            </v-list-item>
          </v-list>
        </v-menu>
        <!-- Send as a split button (EXO-90434), Social's scheduled-post UX: Send, and a
             caret whose menu offers "Schedule send", which opens the date and time card
             anchored on the pair. -->
        <v-menu
          v-model="scheduleMode"
          :close-on-content-click="false"
          content-class="elevation-2 overflow-visible"
          offset-y
          top
          left>
          <template #activator="{ attrs }">
            <div
              v-bind="attrs"
              class="d-flex">
              <!-- Greyed out while the date and time card is open: the way on is its
                   check, or closing it (EXO-90434). -->
              <!-- Editing a scheduled mail, the button is Update: the edits, same date. -->
              <v-btn
                :disabled="disabled || scheduling || scheduleMode || (scheduledEdit && !scheduledChanged)"
                :loading="loading"
                @click="scheduledEdit ? updateScheduled() : sendEmail()"
                class="btn btn-primary composer-send-button">
                {{ scheduledEdit ? $t('emailConnector.mailBox.newEmail.drawer.scheduled.update')
                  : $t('emailConnector.mailBox.newEmail.drawer.send.label') }}
              </v-btn>
              <v-menu
                v-model="scheduleMenu"
                offset-y
                top
                left>
                <template #activator="{ on, attrs: menuAttrs }">
                  <v-btn
                    :disabled="disabled || loading || scheduleMode"
                    :aria-label="$t('emailConnector.mailBox.newEmail.drawer.schedule.openMenu')"
                    :title="$t('emailConnector.mailBox.newEmail.drawer.schedule.openMenu')"
                    min-width="28"
                    class="btn btn-primary px-0 ms-1 schedule-send-menu-button"
                    v-bind="menuAttrs"
                    v-on="on">
                    <v-icon size="16">fas fa-caret-down</v-icon>
                  </v-btn>
                </template>
                <v-list
                  class="pa-0"
                  dense>
                  <v-list-item
                    v-if="scheduledEdit"
                    class="px-2 scheduled-edit-send-now"
                    @click="sendScheduledNow">
                    <v-list-item-icon class="me-2 my-auto">
                      <v-icon size="16">fas fa-paper-plane</v-icon>
                    </v-list-item-icon>
                    <v-list-item-title>
                      {{ $t('emailConnector.mailBox.scheduled.action.sendNow') }}
                    </v-list-item-title>
                  </v-list-item>
                  <!-- In the owner's name too (EXO-90584): the draft records the name, and
                       the send checks the owner's consent again when it goes out. -->
                  <v-list-item
                    :aria-label="scheduleActionLabel"
                    class="px-2 schedule-send-action"
                    @click="openScheduleMode">
                    <v-list-item-icon class="me-2 my-auto">
                      <v-icon size="16">fas fa-clock</v-icon>
                    </v-list-item-icon>
                    <v-list-item-content>
                      <v-list-item-title>
                        {{ scheduleActionLabel }}
                      </v-list-item-title>
                    </v-list-item-content>
                  </v-list-item>
                </v-list>
              </v-menu>
            </div>
          </template>
          <email-connector-schedule-picker
            v-if="scheduleMode"
            :value="scheduledEdit && scheduledEdit.scheduledDate"
            :loading="scheduling || loading"
            :disabled="disabled"
            :confirm-label="$t('emailConnector.mailBox.newEmail.drawer.schedule.confirm')"
            @confirm="onScheduleConfirmed" />
        </v-menu>
      </div>
    </template>
  </pinneable-drawer>
</template>

<script>
import { personName } from '../../js/EmailRecipientDisplay.js';
import {
  escapeHtml,
  forwardedOriginalBody,
  markQuotedOriginal,
  QUOTED_ORIGINAL_CLASS,
  quotedOriginalBody,
  quotedOriginalOf,
  replyQuoteBody,
} from '../../js/EmailReplyQuote.js';
import { keepEmptyLines } from '../../js/EmailComposedBody.js';
import {
  DRAFT_CHANGED_ELSEWHERE,
  DRAFT_CHANGED_EVENT,
  draftFingerprint,
  DROPPED_SAVE,
  droppedSaveOutcome,
  newDraftLocalId,
  withKeptPictures,
  withoutDraftPictures,
} from '../../js/EmailDraftTwoWriters.js';

const DEFAULT_EDITOR_MAX_HEIGHT = 300;

// How long a pause in typing counts as "the user has stopped for a moment". This is
// the LOCAL save, so it can be short: it costs one row and it is what actually
// protects the words.
const LOCAL_SAVE_DEBOUNCE_MS = 1000;

// How long the composer sits untouched before the draft is pushed up to the mail
// server. Deliberately long, and deliberately unlike the number above. The server
// copy exists so the user's OTHER mail clients can see the draft, and those do not
// need it within thirty seconds — while every push re-uploads the entire message
// (IMAP has no update), attachments included. Two minutes of genuine inactivity is
// the point where the user has plainly stopped writing.
//
// It does not run at all once the draft carries a file: see onComposeChanged. The
// arithmetic that makes two minutes reasonable for a page of text makes it
// unreasonable for a page of text plus 20 MB.
const SERVER_PUSH_IDLE_MS = 2 * 60 * 1000;

// Undo send (EXO-90837): the snackbar shows half a second after it is asked for and must
// be gone before the server's timer sends the mail, so it is offered this much less than
// the wait; and the mailbox is told the mail went this much after the wait, the time the
// server's timer and its send take.
const UNDO_SNACKBAR_MARGIN_MS = 1000;
const UNDO_SENT_ANNOUNCE_MS = 3000;

/** The refusal of a send whose other text, the user's own, could not be stored first. */
const TEXT_NOT_KEPT = 'TEXT_NOT_KEPT';

/** The waits before each new try at storing a text kept aside, in milliseconds. */
const KEEP_RETRIES_MS = [1000, 4000];

/** The wait before trying again while the composer is open on another text. */
const KEEP_AGAIN_MS = 30000;

/**
 * A fresh record for the draft one composer session is writing: nothing saved yet,
 * no save in flight, and an empty queue for the saves to come.
 *
 * @returns {object} the session record
 */
function newDraftSession() {
  return {
    // The server's handle on the draft, minted on the first save and unchanged from
    // then on — the IMAP UID cannot play that role, since saving a draft means
    // appending a new message and deleting the old one, so the UID moves under us
    // mid-sentence.
    localId: null,
    // The revision of the text this composer last read or stored. A save, a send or a
    // schedule goes out with the next one, so the server refuses it when somebody else
    // wrote the draft in between (EXO-98514); it is never moved past a text not seen here.
    revision: 0,
    state: null,
    // What the draft said at that revision, and what the saves and sends made since asked
    // to store, whose answers may have been lost or be a refusal (draftFingerprint): a
    // stored text equal to one of them is this composer's.
    known: null,
    sent: [],
    // Every file of the draft, as chips, once it was found changed elsewhere: which of them
    // are pictures of the text depends on which text is on screen.
    files: null,
    // Where the files of a text kept as this draft are by now: {draftLocalId, copies,
    // ownMailbox}, for a text read off the screen before (showKeptDraft, sinceKept).
    // ownMailbox: the server does not know its share as the user's, and it was kept in the
    // user's own mailbox. A share that merely ended still takes the draft.
    kept: null,
    // The edits of a scheduled mail that could not be kept as a new draft are on screen:
    // {alreadySent, refusal, draftLocalId, newLocalId, asked}: whether that mail went out
    // without them, why it could not take them, the draft their pictures are on, the id they
    // were asked under, and what was asked (keptText). Their first save asks again, files
    // included, under that id while nothing changed: an answer may have been lost (writeDraft).
    keepAs: null,
    // The files on screen when the composer was left (flushDraft), null before.
    filesLeft: null,
    // The names of the files that could not follow the text into its draft since the last
    // click on Send: the mail does not go without them unless asked again.
    keptWithout: [],
    // The uploads the draft took with its text: a send asked before that names them still.
    taken: [],
    // The text on screen is stored nowhere, however untouched it looks (keepAsNewDraft).
    unsaved: false,
    // A send or a schedule of it is under way: it finishes on this session, whatever the
    // composer shows by then. left is the text the composer held when it was closed, or
    // opened on another mail, meanwhile: what is kept should the mail not go.
    // askedSignature is what was on screen at the click, as the editor shows it.
    sending: false,
    left: null,
    askedSignature: null,
    // The draft was found deleted, or sent elsewhere, since the last click on Send: a send
    // under way does not go out as a new mail.
    gone: false,
    // The same, until the user says to send its text as a new mail (askWhenGone).
    maybeSent: false,
    // The composer's signature at that revision: anything else on screen is the user's
    // writing since.
    readSignature: null,
    // Moved each time the text on screen is replaced, or the user is asked to choose: a
    // save or a send started before that is not made after it.
    generation: 0,
    // The draft was written elsewhere while the user was writing (EXO-98514): {asking,
    // other}. asking: the user's text is on screen, nothing is saved nor sent, and other
    // is the stored text. Not asking: the stored text is on screen, and other is the
    // user's own, kept aside with the snapshot that can store it.
    conflict: null,
    // How many saves of this session are still in flight, so the footer says "Saving…"
    // for as long as any of them is, and so a close can tell that a draft is on its
    // way into existence even though its id is not back yet.
    pending: 0,
    // The saves of this session, run one after another. Two saves of one draft must
    // never be in flight together: the second would carry no local id while the first
    // is still minting one, and the server would answer it with a SECOND draft of the
    // same reply.
    queue: Promise.resolve(),
    // Set once the drawer has closed on this session, so the closing save is fired
    // exactly once however many times the drawer reports itself closed.
    closed: false,
  };
}

export default {
  data() {
    return {
      newEmailDrawer: false,
      // The three recipient fields hold [{name, address, avatarUrl}] chips. The
      // send payload is still built from them as [{address}] on the way out, so
      // this phase changes the composer without touching the send API.
      to: [],
      cc: [],
      bcc: [],
      // The mailbox somebody shared with the user that this composer was opened from
      // (delegation plan 7.8), as the switcher had it at that moment, or null; and
      // whether the composer answers a message there, for the band's wording.
      sharedMailbox: null,
      sharedMailboxReply: false,
      // The name the mail goes out in (EXO-90583): NONE -- the user's own -- or, when the
      // owner of the mail's shared mailbox allowed it, ON_BEHALF or AS. The mail's, not
      // the view's: a switch of mailbox while composing leaves it as it is.
      sendMode: 'NONE',
      // Whether the owner's mail server refused this mail in their name: the banner and
      // its "Send as yourself" stay until the user sends again or changes the name. The
      // mail is then back in the user's own name on screen, since the owner's can no
      // longer be used.
      sendModeRefused: false,
      // The name the stored draft records (EXO-90584), as it was opened: what a scheduled
      // mail being edited goes out in unless its Update says otherwise.
      recordedSendMode: null,
      // Whether the stored draft opened is a scheduled mail being edited (EXO-90584).
      resumingScheduled: false,
      // The mailbox the mail belongs to (EXO-90595): the share's delegation id, or null
      // for the user's own. Set when the composer opens -- from the switcher for a new
      // mail, from the draft itself for a resumed one -- and never from the switcher
      // afterwards: a draft's first save records it on the server, and every send names
      // it. sharedMailbox above is its switcher entry, null once it is no longer shared.
      mailboxDelegationId: null,
      // What the server says of that mailbox for a resumed draft ({ownerFullName,
      // shared, ...}), null until it answered or for the user's own mailbox.
      draftMailbox: null,
      // What is typed into each field but not yet a chip. Send stays reachable
      // while To holds something, so clicking Send can blur the field into
      // committing it. After that blur, anything still pending is text the field
      // REFUSED as an address -- so it is also the signal that the mail would
      // leave short of a recipient the user believes they addressed. Cc and Bcc
      // carry it for that second reason only; they never gate Send on their own.
      pendingTo: '',
      pendingCc: '',
      pendingBcc: '',
      email: {
        mailHeaderId: null,
        to: [],
        cc: [],
        bcc: [],
        subject: '',
        content: {
          body: ''
        },
      },
      attachments: [],
      draggingImage: false,
      storingImages: 0,
      loading: false,
      // The split Send button's caret menu, and the date and time card it opens
      // (EXO-90434).
      scheduleMenu: false,
      scheduleMode: false,
      scheduling: false,
      // The scheduled mail on screen, when the composer edits one (EXO-90434, Outlook's
      // way): it stays scheduled while the composer is open, nothing is saved until
      // Update, and closing without a change leaves it as it was. {draftLocalId,
      // scheduledDate, timeZone, removedIds}: removedIds are its stored files taken off
      // on screen, removed on the server only with the update.
      scheduledEdit: null,
      // When the mail on screen was scheduled before being taken out of its schedule to
      // be edited: the banner says it is a draft again, and the picker starts there.
      previousScheduledDate: null,
      // Whether this mail asks its recipients for a read receipt (EXO-90435): the user's
      // "request by default" when the composer opens, the draft's own choice when one is
      // resumed. Sent with every save, send and schedule -- the server reads a missing
      // value as "no".
      readReceiptRequested: false,
      // The More options (⋮) menu before Send.
      moreOptionsMenu: false,
      title: '',
      editorMaxHeight: 0,
      // The message a reply or a forward quotes when the reader held its remote images
      // back and the user did not load them (EXO-93684): {mailRemoteId, folder, forward},
      // what the composer reads it again by if the user asks for its images. Null when
      // nothing is held back, or the composer is not on a reply or a forward.
      quoteSource: null,
      // What the quoted original held, as the editor serialises it, when the editor took the
      // quote over: it tells a quote the user left alone from one they edited. Taken from the
      // editor on both sides, since the value the editor emits is not serialised the same way.
      quoteBaseline: null,
      // Whether the editor's baseline above is taken: the notice's button waits for it, since
      // a click before it could not tell an edited quote from an untouched one.
      quoteBaselineReady: false,
      quoteLoading: false,
      // The draft this composer session is writing, as ONE record rather than a
      // scattering of fields. Every save reads the draft's identity from here and
      // writes back to this same object, and opening the composer on something else
      // puts a new record in its place — so a save still in flight when the drawer
      // closes goes on talking about the draft it was given, and can neither be handed
      // the next draft's text nor hand its own id to the next composer session.
      draftSession: newDraftSession(),
      // The draft session and generation the no-subject question was asked on.
      subjectAsked: null,
      // The opening whose signature and preferences are being read, null when none is.
      opening: null,
      // The composed text as it stood at the last save, so a save that would change
      // nothing is never made. Comparing what we have against what we sent is cheaper
      // and more honest than trying to track "dirty" through a dozen input events.
      savedSignature: null,
      localSaveTimer: null,
      serverPushTimer: null,
      discarding: false,
      // Said once per composer session, not once per save: an account with no Drafts
      // folder would otherwise repeat it on every pause in typing.
      localOnlyNotified: false,
      // Same discipline for the "your other mail client removed the copy of this
      // draft" notice: it is true until the next push puts a new copy up, so an
      // unthrottled version would repeat on every autosave in between.
      serverCopyGoneNotified: false,
      // True for the instant in which the editor hands the prefill back (see
      // onEditorReady), so that echo is not mistaken for the user typing.
      editorEchoing: false,
    };
  },
  created() {
    this.$root.$on('open-new-email-drawer', (email, forward, replyAll, prefill) => {
      this.open(email, forward, replyAll, prefill);
    });
    this.$root.$on('send-email', this.sendWithoutSubject);
    this.$root.$on('resume-draft', (draft) => {
      this.resume(draft);
    });
    this.$root.$on('edit-scheduled-email', this.editScheduledEmail);
    document.addEventListener(DRAFT_CHANGED_EVENT, this.onDraftChanged);
  },
  beforeDestroy() {
    document.removeEventListener(DRAFT_CHANGED_EVENT, this.onDraftChanged);
    this.$root.$off('edit-scheduled-email', this.editScheduledEmail);
  },
  watch: {
    // One watcher per field the draft is made of, all landing on the same handler.
    // A single deep watcher on `email` would not see the recipient chips, which live
    // outside it, and would fire on the fields that are not part of the draft.
    to() {
      this.onComposeChanged();
    },
    cc() {
      this.onComposeChanged();
    },
    bcc() {
      this.onComposeChanged();
    },
    'email.subject'() {
      this.onComposeChanged();
    },
    // Attaching a file is not a change to save — the server stored it and stepped the
    // revision itself. What it IS, is a reason to take down an idle push that was
    // already counting: from the moment a file is on the draft, every push re-uploads
    // it, and the countdown was armed when there was nothing to re-upload. Without
    // this, the file attached at second 119 of a two-minute idle goes up one second
    // later, and again on the next pause.
    attachments() {
      if (this.attachments.length) {
        clearTimeout(this.serverPushTimer);
        this.serverPushTimer = null;
      }
    },
    'email.content.body'() {
      this.onComposeChanged();
    },
    // The read-receipt choice is part of the draft (EXO-90435): changing it is an edit,
    // saved like the words are.
    readReceiptRequested() {
      this.onComposeChanged();
    },
    // So is the name it goes out in (EXO-90584): the draft records it with every save.
    sendMode() {
      this.onComposeChanged();
    },
  },
  computed: {
    /**
     * What the reader's notice needs to offer the quote's images: that they are held
     * back. Nothing while no image is.
     *
     * @returns {object} the content the notice reads, or null
     */
    quoteBannerContent() {
      return this.quoteSource ? { remoteContentBlocked: true } : null;
    },
    /**
     * Whether the notice's buttons wait: while the quoted message is being read, and
     * until the editor has taken the quote over and its baseline is taken (see
     * {@link onEditorReady}).
     *
     * @returns {boolean} true while the buttons are disabled
     */
    quoteBannerLoading() {
      return this.quoteLoading || !this.quoteBaselineReady;
    },
    /**
     * The shapes the user may write in the owner's name in, for the mail's own shared
     * mailbox only (EXO-90583) -- never another share's. A scheduled mail being edited
     * offers them too: it goes out in the name it records (EXO-90584).
     *
     * @returns {Array} ON_BEHALF and AS, as allowed now; empty otherwise
     */
    identityModes() {
      if (!this.sharedMailbox || this.sharedMailbox.delegationId !== this.mailboxDelegationId) {
        return [];
      }
      return this.sharedMailbox.sendModes || [];
    },
    /**
     * Whether the mail goes out in the owner's name (EXO-90583).
     *
     * @returns {Boolean} true on behalf of the owner, or as them
     */
    inOwnersName() {
      return this.sendMode !== 'NONE';
    },
    /**
     * The shared mailbox owner's name, for the sentences about writing in it.
     *
     * @returns {String} the name, or their address
     */
    sharedMailboxOwnerName() {
      return this.sharedMailbox?.ownerFullName || this.sharedMailbox?.ownerMailbox || '';
    },
    /**
     * Whether the mail belongs to a shared mailbox the switcher no longer offers: a
     * resumed draft, or a scheduled mail being edited, whose share has ended (EXO-90595).
     *
     * @returns {Boolean} true when the mail's mailbox is no longer shared with the user
     */
    mailboxUnshared() {
      return !!this.mailboxDelegationId && this.draftMailbox?.shared === false;
    },
    /**
     * The warning of a mail whose mailbox is no longer shared, naming its owner when the
     * server could.
     *
     * @returns {String} the warning
     */
    mailboxUnsharedText() {
      const owner = this.draftMailbox?.ownerFullName || this.draftMailbox?.ownerMailbox;
      return owner
        ? this.$t('emailConnector.mailBox.sharedMailbox.composer.unsharedOwner', { 0: owner })
        : this.$t('emailConnector.mailBox.sharedMailbox.composer.unshared');
    },
    /**
     * Whether the shared mailbox's owner is among the copied (or direct) recipients --
     * what the band's "Copy the owner" box shows, read off the chips so that removing
     * the owner's chip by hand unticks it.
     *
     * @returns {Boolean} true when the owner gets the mail
     */
    ownerCopied() {
      const owner = this.sharedMailbox?.ownerMailbox?.trim().toLowerCase();
      return !!owner && [...this.to, ...this.cc].some(recipient => recipient.address?.trim().toLowerCase() === owner);
    },
    /**
     * Whether the shared mailbox's owner is a direct recipient -- a reply to a mail the
     * owner sent -- in which case "Copy the owner" has nothing to take away.
     *
     * @returns {Boolean} true when the owner is in To
     */
    ownerInTo() {
      const owner = this.sharedMailbox?.ownerMailbox?.trim().toLowerCase();
      return !!owner && this.to.some(recipient => recipient.address?.trim().toLowerCase() === owner);
    },
    /**
     * Switches the drawer's own container focus off, so the cursor can land in a
     * field instead.
     * <p>
     * exo-drawer focuses its container 50ms after opening, which takes focus back
     * from anything we focused first -- the cursor then sits on the drawer itself and
     * typing goes nowhere. Bound through an object rather than written as an
     * attribute because the accessibility rule flags the name wherever it appears,
     * including here, where it is being switched OFF in favour of focusing a real
     * input -- which is what that rule is protecting in the first place.
     *
     * @returns {object} the drawer binding
     */
    containerFocusOff() {
      return {autofocus: false};
    },
    /**
     * Whether Send is unavailable: no recipient at all, or an attachment still
     * going up.
     *
     * A recipient typed but not yet committed counts: the button must stay live
     * so that pressing it blurs the field, which commits the chip, before the
     * click lands. A disabled button receives no mousedown, so gating on the
     * chip list alone left a filled To field with no way to send from it.
     *
     * @returns {boolean} true when sending must wait
     */
    disabled() {
      return (!this.to.length && !this.pendingTo) || this.attachments.some(attachment => attachment.uploading)
        // Neither text goes out before the user said which (EXO-98514).
        || this.choosingDraftText;
    },
    /**
     * Whether the user is being asked which of two texts of the draft to keep
     * (EXO-98514): nothing is saved nor sent meanwhile.
     *
     * @returns {boolean} true while the question stands
     */
    choosingDraftText() {
      return !!this.draftSession.conflict?.asking;
    },
    /**
     * Whether the composer holds anything at all — which is also what makes a draft
     * worth saving and a Discard button worth offering.
     * <p>
     * Named for what reads it: the Discard button, the autosave, the closing save and
     * the server push all ask for `hasContent`. It kept its older name, confirmClose,
     * when the drafts work (EXO-89337) stopped binding it to the drawer's close
     * confirmation, so every one of those read an undefined property: no autosave, no
     * closing save, no Discard button -- a draft was only ever stored when a file or a
     * schedule forced one (found by EXO-90435, whose read-receipt choice rides the
     * draft's saves).
     *
     * @returns {boolean} true when the composer holds anything
     */
    hasContent() {
      // A recipient typed but not yet a chip is work too: closing over it used
      // to discard it silently, which is the same loss the pending term was
      // introduced to notice.
      // A file counts too. Attaching one to an empty composer is an ordinary way to
      // start a mail, and it is already a draft the moment it is stored — so the
      // Discard button has to be there to throw it away, and the closing save has to
      // have something to announce.
      return !!(this.email.content.body || this.email.subject) || !!this.to.length || !!this.cc.length || !!this.bcc.length
          || !!this.pendingTo || !!this.pendingCc || !!this.pendingBcc
          || !!this.attachments.length;
    },
    /**
     * Whether the scheduled mail being edited has been changed on screen: its text or
     * recipients, a file taken off, or one added. Only then is Update offered, and
     * closing asks first (EXO-90434).
     *
     * @returns {boolean} true when there is something to update
     */
    scheduledChanged() {
      if (!this.scheduledEdit) {
        return false;
      }
      return (this.savedSignature !== null && this.composeSignature() !== this.savedSignature)
        // A name other than the one the mail records, the band's own fallback included
        // (EXO-90584): it goes out in the recorded one until the Update.
        || this.draftSendMode() !== this.recordedSendMode
        || this.scheduledEdit.removedIds.length > 0
        || this.attachments.some(attachment => attachment.uploadId || attachment.uploading);
    },
    /**
     * @returns {string} the edited scheduled mail's banner: "Scheduled for {date}"
     */
    scheduledEditBanner() {
      return this.$t('emailConnector.mailBox.newEmail.drawer.schedule.scheduledFor', {
        0: this.$emailConnectorMailBoxService.formatScheduledDate(this.scheduledEdit.scheduledDate, this.scheduledEdit.timeZone),
      });
    },
    /**
     * @returns {string} the caret menu's schedule entry: "Schedule send", or "Change
     *          time..." for a scheduled mail being edited
     */
    scheduleActionLabel() {
      return this.$t(this.scheduledEdit ? 'emailConnector.mailBox.newEmail.drawer.scheduled.changeTime'
        : 'emailConnector.mailBox.newEmail.drawer.schedule.label');
    },
    /**
     * The quiet line beside the Discard button that says where the draft stands.
     * Only ever says something once there is a draft to say it about.
     *
     * @returns {string} the label, or an empty string when there is nothing to say
     */
    draftStatusLabel() {
      if (this.draftSession.pending > 0) {
        return this.$t('emailConnector.mailBox.newEmail.drawer.draft.saving');
      }
      if (!this.draftSession.localId || this.choosingDraftText) {
        return '';
      }
      if (this.draftSession.state === 'SYNCED') {
        return this.$t('emailConnector.mailBox.newEmail.drawer.draft.savedOnServer');
      }
      return this.$t('emailConnector.mailBox.newEmail.drawer.draft.savedLocally');
    },
    /**
     * Whether the draft's last save reached the user's mailbox, shown as a
     * cloud icon beside the draft status rather than a longer label.
     * False while a save is in flight, since the status then says "Saving".
     *
     * @returns {boolean} true when the draft is synced to the mailbox
     */
    draftSyncedToMailbox() {
      return this.draftSession.pending === 0
        && !!this.draftSession.localId
        && !this.choosingDraftText
        && this.draftSession.state === 'SYNCED';
    }
  },
  methods: {
    /**
     * Opens the composer for a new mail, a reply, a reply-all or a forward.
     *
     * prefill ({to: [{name, address}]}) seeds a NEW email's recipients — the
     * Contacts drawer's "compose to" hand-off. It only applies when no email is
     * passed, so reply/forward prefills stay exactly what they were.
     *
     * The user's signature is injected HERE and only here — never in resume(),
     * whose body is the draft's verbatim text (the signature is already in it,
     * or was deleted on purpose), and never at send, which mails what is on
     * screen. One injection point is what makes duplication structurally
     * impossible. On a reply it goes ABOVE the quote: the fold boundary is the
     * first quoted block, and a signature below it would be swallowed by the
     * fold in the recipient's reader.
     *
     * @param {object} email - the message being replied to or forwarded
     * @param {boolean} forward - whether this is a forward
     * @param {boolean} replyAll - whether the reply addresses everyone
     * @param {object} prefill - recipients to seed a new mail with
     * @returns {Promise} resolves once the composer is open
     */
    async open(email, forward, replyAll, prefill) {
      const opening = {};
      this.opening = opening;
      // Awaited before anything is written into the body, because the prefill
      // IS the body: patching a signature in after the drawer opened would race
      // the editor echo and the saved-signature stamp.
      const [signature, readReceiptDefault] = await Promise.all([this.signatureBlock(), this.readReceiptDefault()]);
      if (opening !== this.opening) {
        // Another mail was opened since: the last one asked for is the one shown.
        return;
      }
      this.opening = null;
      // Only now, in one go with the fields below: what was on screen is left once, and
      // nothing of it, its recipients included, is under the new mail's session.
      this.leaveDraft();
      this.emptyComposer();
      this.readReceiptRequested = readReceiptDefault;
      this.title = this.drawerTitle(email, forward);
      this.seedRecipients(email, forward, replyAll, prefill);
      this.seedSharedMailbox(email, forward);
      // A subject and a body, seeded the same way the recipients are. Opening
      // the composer from elsewhere was only ever half an offer: an add-on with
      // something to send -- a visio room's link, a document, a note -- could
      // open the drawer but not put the thing in the message, so the user was
      // left to paste it themselves. The fields are already here and already
      // bound; they were simply never filled from a prefill.
      if (!email && prefill?.subject) {
        this.email.subject = prefill.subject;
      }
      if (email) {
        this.seedAnsweredBody(email, forward, signature);
        this.holdQuoteRemoteContent(email, forward);
      } else {
        this.seedNewMailBody(prefill, signature);
      }
      this.newEmailDrawer = true;
      this.$nextTick(() => this.measureEditorMaxHeight());
      // Whatever the reply/forward prefill just put in the fields is the draft's
      // starting point, not an edit of it: record it as already saved so opening a
      // reply does not immediately write a draft nobody has typed a word into.
      this.$nextTick(() => {
        this.savedSignature = this.composeSignature();
        if (forward) {
          this.carryForwardedFiles(email);
        }
      });
    },
    /**
     * Remembers that the quote holds the message's remote images back, so the user can
     * ask for them (EXO-93684). The quote is the message as the reader showed it: the
     * images the user did not load there are not fetched here, and the mail goes out
     * without them unless the user loads them with the notice above the editor.
     *
     * @param {object} email - the message being replied to or forwarded, as the reader showed it
     * @param {boolean} forward - whether this is a forward
     * @returns {void}
     */
    holdQuoteRemoteContent(email, forward) {
      const held = !!email.content?.remoteContentBlocked && !!email.mailRemoteId;
      this.quoteSource = held ? { mailRemoteId: email.mailRemoteId, folder: email.folder, forward: !!forward } : null;
    },
    /**
     * The quoted message's region of the editor, when the user left it as it was.
     *
     * @returns {Element|null} the region, null when the user changed or removed it
     */
    untouchedQuoteHolder() {
      const editor = this.$refs.emailContent?.editor;
      const holder = editor?.editable?.()?.$?.querySelector?.(`.${QUOTED_ORIGINAL_CLASS}`);
      return holder && quotedOriginalOf(editor.getData()) === this.quoteBaseline ? holder : null;
    },
    /**
     * Says that the user edited the quote, so the images cannot be added to it without
     * losing what they wrote, and takes the notice down: it has nothing left to offer.
     *
     * @returns {void}
     */
    giveUpEditedQuote() {
      this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.remoteContent.quoteEdited'), 'warning');
      this.quoteSource = null;
      this.quoteBaseline = null;
    },
    /**
     * Reads the quoted message again with its remote images, the user having asked for
     * them, and puts them in the quote. A quote the user edited is not read at all. A
     * failure says so and leaves the quote as it is.
     *
     * @returns {Promise<void>} resolved once shown or given up
     */
    loadQuoteRemoteContent() {
      const source = this.quoteSource;
      // No editor yet: the quote is the one seeded and there is nothing to compare it with.
      if (!source || this.quoteLoading || !this.$refs.emailContent?.editor) {
        return Promise.resolve();
      }
      if (!this.untouchedQuoteHolder()) {
        this.giveUpEditedQuote();
        return Promise.resolve();
      }
      this.quoteLoading = true;
      return this.$emailConnectorMailBoxService.getEmailByRemoteId(source.mailRemoteId, source.folder, { broadcast: false, remoteContent: true })
        .then(read => this.showQuoteRemoteContent(read?.content, source))
        .catch(() => this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.remoteContent.loadError'), 'error'))
        .finally(() => this.quoteLoading = false);
    },
    /**
     * Replaces the quoted message in the editor by the one read with its remote images.
     * Only a quote the user left as it was is replaced: one they edited while the message
     * was being read would lose what they wrote in it, so it says so and stays. A message
     * that came back without a body is a failed read.
     *
     * @param {object} content - the quoted message's content, read with its remote images
     * @param {object} source - the quote this answers, as {@link holdQuoteRemoteContent} recorded it
     * @returns {void}
     */
    showQuoteRemoteContent(content, source) {
      if (source !== this.quoteSource) {
        // The composer is on another message by now.
        return;
      }
      if (this.loading || this.scheduling) {
        // The mail is going out. A write now makes the editor report a change, which arms the
        // draft autosave after the send cancelled it: a draft of a mail already sent would be
        // saved. The mail leaves as the user last saw it, and the notice stays for a send that fails.
        return;
      }
      const original = source.forward
        ? forwardedOriginalBody(content?.body, content?.html)
        : quotedOriginalBody(content?.body, content?.html);
      if (!original) {
        throw new Error('The message came back without a body');
      }
      const holder = this.untouchedQuoteHolder();
      if (!holder) {
        this.giveUpEditedQuote();
        return;
      }
      const editor = this.$refs.emailContent.editor;
      if (typeof window.DOMPurify?.sanitize !== 'function' || typeof editor.dataProcessor?.toHtml !== 'function') {
        throw new Error('The platform purifier or the editor data processor is not loaded');
      }
      // The loaded message has had the server's cleaning only. It is purified with the platform's
      // DOMPurify, the purifier RichEditor applies to the body it is given, converted by the data
      // processor as the editor converts what setData receives, and written into the quote's region
      // alone: what the user typed around it is not rewritten.
      holder.innerHTML = editor.dataProcessor.toHtml(window.DOMPurify.sanitize(original), { context: 'div', fixForBody: false });
      // setData starts the widgets of what it writes; this write does it itself.
      editor.widgets?.checkWidgets?.();
      editor.fire('change');
      this.quoteSource = null;
      this.quoteBaseline = null;
    },
    /**
     * The body a new mail opens with: an empty line for the words, then the signature
     * under them. When an add-on prefilled a body, that body IS the words, so the
     * signature goes under it rather than replacing it.
     *
     * @param {object} prefill - recipients and content to seed a new mail with
     * @param {string} signature - the signature block, empty when the user has none
     * @returns {void}
     */
    seedNewMailBody(prefill, signature) {
      const opening = prefill?.body || '';
      if (signature) {
        this.email.content.body = opening ? `${opening}<br><br>${signature}` : `<br><br>${signature}`;
      } else if (opening) {
        this.email.content.body = opening;
      }
    },
    /**
     * The subject and body of a reply or a forward: the message being answered, quoted
     * under the cursor, with the signature above the fold boundary.
     *
     * @param {object} email - the message being replied to or forwarded
     * @param {boolean} forward - whether this is a forward
     * @param {string} signature - the signature block, empty when the user has none
     * @returns {void}
     */
    seedAnsweredBody(email, forward, signature) {
      if (forward) {
        const forwarded = this.buildForwardedBody(email);
        // Above the forwarded-message header: the forward's own words go at
        // the top, and the signature belongs to them, not to the quoted mail.
        this.email.content.body = signature ? `<br><br>${signature}\n${forwarded}` : forwarded;
      } else {
        // The message being answered, quoted under the cursor. Built the same way
        // whether this is a reply or a reply-all: those two differ in who receives
        // the answer, never in what is being answered. The signature sits between
        // the caret and the quote — above the fold boundary, where the recipient's
        // reader actually shows it.
        const quote = replyQuoteBody(this.replyAttribution(email), email.content?.body, email.content?.html);
        this.email.content.body = signature ? `<br><br>${signature}${quote}` : quote;
      }
      this.email.subject = `${forward
        ? this.$t('emailConnector.mailBox.forwardEmail.drawer.subject.prefix')
        : this.$t('emailConnector.mailBox.replyEmail.drawer.subject.prefix')} ${email.subject || ''}`;
    },
    /**
     * Puts the cursor where the writing starts.
     * <p>
     * On a new message that is the recipients field, so the address can be typed
     * without reaching for the mouse first.
     * <p>
     * Bound to the drawer's own opened event, and the drawer's autofocus turned off:
     * exo-drawer focuses its container 50ms after opening, so anything focused before
     * that -- on nextTick, say -- is silently taken back and the cursor ends up
     * nowhere. Turning it off loses nothing, since focus still lands inside the
     * drawer, on a field that can actually be typed into. On a reply or a forward the recipients
     * are already filled in and the words are what is missing, so the cursor belongs
     * in the body instead -- landing it on a field that is already correct would just
     * be somewhere to tab out of.
     *
     * @param {number} attempt - how many times this has already waited for the field
     * @returns {void}
     */
    focusFirstEmptyField(attempt) {
      const tries = attempt || 0;
      if (!this.newEmailDrawer || tries > 12) {
        return;
      }
      if (this.to.length) {
        // A reply or a forward already has its recipients; the words are what is
        // missing, so the cursor belongs in the body. No retry: the editor either
        // exists by now or the next ready callback will do it.
        this.$refs.emailContent?.editor?.focus?.();
        return;
      }
      const field = this.$refs.toField;
      const input = field?.$el?.querySelector('input');
      if (input && document.activeElement === input) {
        return;
      }
      field?.focusInput?.();
      // Asking for focus is not the same as getting it: an element that has not been
      // laid out yet accepts the call and stays unfocused, and the drawer announces
      // itself open before its contents are laid out. That is why this worked once
      // and then stopped -- on the first open the field did not exist yet, so the
      // wait below happened to cover the layout, and on every open after it the field
      // was there and focus was asked for far too early. So: check whether it took,
      // and ask again until it does.
      setTimeout(() => this.focusFirstEmptyField(tries + 1), 50);
    },
    /**
     * The user's EMAIL signature as a block ready to sit in the body, or an
     * empty string when they turned it off, have none, or it cannot be read —
     * a composer that fails to open over a signature fetch would be the wrong
     * trade in every one of those cases.
     *
     * Not to be confused with composeSignature() below, which is the draft
     * dirty-check's fingerprint of the composed state and has nothing to do
     * with email signatures.
     *
     * Fetched fresh on every open rather than cached: the settings screen may
     * have changed it since, and one small GET per composer open is cheaper
     * than a staleness bug.
     *
     * @returns {Promise<string>} the signature markup, or an empty string
     */
    signatureBlock() {
      return this.$emailConnectorCommonService.getEmailSignature()
        .then(signature => {
          if (!signature || signature.enabled === false) {
            return '';
          }
          // Whatever the user's signature says, verbatim. The logo lives inside it
          // like any other picture -- moved, resized or deleted in the settings
          // drawer -- so there is nothing to append here and no second copy to keep
          // in step.
          const html = signature.customHtml || signature.defaultHtml || '';
          return html ? `<div class="ec-signature">${html}</div>` : '';
        })
        .catch(() => '');
    },
    /**
     * Whether a new mail asks for a read receipt before the user says anything: their
     * "request by default" preference (EXO-90435). Read at every opening, so a change in
     * the settings applies to the next mail; an unreadable preference is "no".
     *
     * @returns {Promise<boolean>} the default
     */
    readReceiptDefault() {
      return this.$emailConnectorCommonService.getReadReceiptSettings()
        .then(settings => !!settings?.requestByDefault)
        .catch(() => false);
    },
    /**
     * Brings the files of the message being forwarded onto this forward, as the same
     * chips the user's own attached files produce — removable, counted against the
     * same size cap, and carried by the draft if the composer is closed and reopened.
     *
     * Forwarding used to be a prefill and nothing else: a quoted header, the original's
     * body, and not a glance at its files. The forward went out with none of them and
     * nothing said so.
     *
     * Three things happen here, in this order and for a reason each:
     *
     * - A placeholder chip per file appears IMMEDIATELY, in the "uploading" state. It
     *   is not decoration: it is what the Send button reads to stay disabled. Without
     *   it a fast user could address the forward and send it in the second the copy
     *   takes, and the mail would go out without the files — the very defect, moved
     *   into a smaller window.
     *
     * - A draft is forced into existence, through the same queued save the paperclip
     *   uses, because a stored file has nowhere to live but a draft. This is what makes
     *   an opened forward a draft in the Drafts folder even if the user closes it
     *   without typing — deliberate, and the same thing Gmail does: the files really
     *   were copied, and a draft they can see and discard is the honest record of that.
     *
     * - The chips are rebuilt from the draft the server answers with, so what is on
     *   screen is what the draft actually carries — including a file the user attached
     *   by hand while the copy was in flight, which the answer already knows about.
     *   Anything still going up on this side is kept, since the draft does not know
     *   about it yet.
     *
     * Closing the drawer while the copy is in flight is safe rather than lucky: the copy
     * runs in the session's queue, so the closing save waits for it, and is sent once more from
     * the revision it left. What is sent is built from the row.
     *
     * @param {object} email - the message being forwarded
     * @returns {void}
     */
    carryForwardedFiles(email) {
      const files = email?.content?.attachments || [];
      if (!files.length) {
        return;
      }
      const session = this.draftSession;
      this.attachments = files.map((file, index) => ({
        key: `forwarded-${index}`,
        id: null,
        name: file.name,
        title: file.name,
        mimeType: file.mimeType,
        mimetype: file.mimeType,
        size: file.size || 0,
        uploadId: null,
        // Both true until the server answers: "uploading" is what disables Send, and
        // "forwarded" is how the rebuild below tells these placeholders apart from a
        // file the user is really uploading at the same moment.
        uploading: true,
        forwarded: true,
      }));
      this.forceDraft(session)
        .then(() => {
          if (!session.localId || session !== this.draftSession) {
            // No draft could be created, or the composer has moved on to another
            // message while this was starting. Either way these files have nothing to
            // belong to.
            throw new Error('No draft to forward onto');
          }
          return this.enqueue(session, () => this.$emailConnectorMailBoxService.addForwardedAttachments(session.localId, email.mailRemoteId, email.folder));
        })
        .then(forwarded => {
          if (session !== this.draftSession) {
            return;
          }
          this.applyDraftRevision(session, forwarded?.draft);
          // Only onto a composer that is still on screen. A drawer closed while the copy
          // was in flight has already emptied its chips, and writing them back would put
          // the closed forward's files in front of whatever is opened next.
          if (this.newEmailDrawer) {
            this.adoptStoredAttachments(forwarded?.draft);
          }
          // Said whether or not the drawer is still open: the draft was saved, and which
          // files it does NOT carry is worth knowing either way.
          this.notifyFilesLeftBehind(forwarded?.notAttached);
        })
        .catch(() => {
          if (session !== this.draftSession) {
            return;
          }
          // The placeholders stood for files that are not on the draft. They go, so the
          // composer shows only what the forward will really carry, and the user is
          // told rather than left to notice.
          if (this.newEmailDrawer) {
            this.attachments = this.attachments.filter(attachment => !attachment.forwarded);
          }
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.forward.attach.error'), 'error');
        });
    },
    /**
     * Puts the files a draft carries on screen as chips, keeping anything of this
     * session's that is still on its way up.
     *
     * The draft is the authority on what is stored — it knows about a file attached
     * from another tab, and about one attached here while a forward's copy was in
     * flight — but it cannot know about a chip whose upload has not landed yet, and
     * dropping that one would hide a file that is about to be on the draft.
     *
     * @param {object} draft - the draft as the server answered with it
     * @returns {void}
     */
    adoptStoredAttachments(draft) {
      const stillGoingUp = this.attachments.filter(attachment => attachment.uploading && !attachment.forwarded);
      this.attachments = [...this.storedAttachmentChips(draft), ...stillGoingUp];
    },
    /**
     * Lets a picture be dropped or pasted straight into the message.
     * <p>
     * Bound on CKEditor's own paste and drop events: the editable lives in an iframe,
     * so a listener on this component's element never sees either, and CKEditor hands
     * over the files already extracted from the clipboard — which is the same path a
     * screenshot takes, since a screenshot arrives as a pasted file rather than as a
     * drag.
     * <p>
     * The listeners on the editor survive for its lifetime. The ones on its document do
     * not, which is the whole of why dragging a picture in stopped working: writing the
     * body — a signature, a reply quote, a draft being resumed — calls setData, and
     * setData on a framed editable rewrites that document with document.write after
     * calling clearListeners() on it. Everything bound here at ready was therefore gone
     * before the user could drag anything, and with the dragover listener went the
     * preventDefault that tells the browser a drop is allowed: Blink then fires no drop
     * event at all, so nothing arrived and nothing complained. Firefox hid it, its own
     * contenteditable being willing to drop an image in unaided -- the same way its
     * native resize handles hid the missing image widget in EXO-89447's first round.
     * <p>
     * So they are bound on contentDom, which fires again on every one of those rewrites.
     * @returns {void}
     */
    bindInlineImageDrops() {
      const editor = this.$refs.emailContent && this.$refs.emailContent.editor;
      if (!editor || editor.emailInlineImagesBound) {
        return;
      }
      // The editor outlives a single open() of this drawer, so binding on every
      // ready would stack a second handler and upload each picture twice.
      editor.emailInlineImagesBound = true;
      editor.on('paste', this.onEditorFilesDropped);
      editor.on('drop', this.onEditorFilesDropped);
      editor.on('contentDom', () => this.bindEditorDocumentDrops(editor));
      this.bindEditorDocumentDrops(editor);
      // The wrapper is this component's own element, in the page rather than in the
      // iframe, so it needs binding once and keeps its listeners throughout.
      const wrapper = this.$refs.editorWrapper;
      if (wrapper) {
        wrapper.addEventListener('dragover', this.onDragOverEditor);
        wrapper.addEventListener('drop', this.onEditorDropped);
      }
    },
    /**
     * Puts the drag listeners on the editable's document, however many times it is
     * rebuilt underneath us.
     * <p>
     * Re-adding is free when the document is the same one: these are the component's own
     * bound methods, so the reference does not change between calls and the browser
     * ignores a listener it already holds. When the document is a new one — which is the
     * case this exists for — they are the only way the drag is seen at all.
     *
     * @param {object} editor - the CKEditor instance
     * @returns {void}
     */
    bindEditorDocumentDrops(editor) {
      const editorDocument = editor?.document?.$;
      if (!editorDocument) {
        return;
      }
      editorDocument.addEventListener('dragover', this.onDragOverEditor);
      editorDocument.addEventListener('drop', this.onEditorDropped);
    },
    /**
     * Takes the drop target down, and the picture off the event if nobody else has.
     * <p>
     * CKEditor's own path is the one that should carry the picture: it works out where
     * the drop landed, moves the caret there, and hands the files over, so the picture
     * arrives where it was aimed rather than wherever the cursor happened to be. This
     * reads the same files straight off the native event, for the drop CKEditor never
     * hears about — one on the wrapper rather than the editable, or one in a browser
     * that declines to route it — and defers to that path whenever it did run.
     * <p>
     * Only for a drop carrying image files: moving a picture or a word within the
     * message carries none, and belongs to CKEditor alone.
     *
     * @param {DragEvent} event - the native drop event
     * @returns {void}
     */
    onEditorDropped(event) {
      clearTimeout(this.dragOverTimer);
      this.draggingImage = false;
      const images = this.imagesFromTransfer(event.dataTransfer);
      if (!images.length) {
        return;
      }
      // Prevented for the same reason the editor event is cancelled: without it the
      // browser navigates away to the dropped file.
      event.preventDefault();
      if (this.claimImages(event.dataTransfer)) {
        images.forEach(image => this.insertInlineImage(image));
      }
    },
    /**
     * The image files carried by a drop or a paste, and nothing else.
     *
     * @param {DataTransfer} transfer - a native DataTransfer, or CKEditor's wrapper
     * @returns {Array} the image files, empty when there are none
     */
    imagesFromTransfer(transfer) {
      if (!transfer) {
        return [];
      }
      // CKEditor's wrapper answers getFilesCount()/getFile(); a native DataTransfer
      // answers files. Both are read here so one reading of "which files" serves the
      // handler on CKEditor's event and the handler on the browser's.
      const count = transfer.getFilesCount ? transfer.getFilesCount() : (transfer.files?.length ?? 0);
      const images = [];
      for (let index = 0; index < count; index++) {
        const file = transfer.getFile ? transfer.getFile(index) : transfer.files[index];
        if (file && (file.type || '').startsWith('image/')) {
          images.push(file);
        }
      }
      return images;
    },
    /**
     * Shows the drop target while a file is being dragged over the editor.
     * <p>
     * Driven off {@code dragover}, which repeats while the pointer moves, rather than
     * off the enter/leave pair: those fire on every element the pointer crosses, so
     * counting them across an iframe boundary flickers. Instead the marker is put up
     * on each {@code dragover} and taken down shortly after they stop arriving, which
     * is steady wherever the pointer goes.
     * <p>
     * Only for a drag that carries files — dragging a word of text around the message
     * is not an invitation to drop a picture.
     *
     * @param {object} event - the browser drag event
     * @returns {void}
     */
    onDragOverEditor(event) {
      const types = event?.dataTransfer?.types;
      if (!types || !Array.prototype.includes.call(types, 'Files')) {
        return;
      }
      // Without this the browser opens the dropped file in a new tab instead.
      event.preventDefault();
      this.draggingImage = true;
      clearTimeout(this.dragOverTimer);
      this.dragOverTimer = setTimeout(() => this.draggingImage = false, 150);
    },
    /**
     * Takes the images out of a paste or a drop and leaves everything else alone.
     * <p>
     * Cancelled only when there is an image to take, so pasting text, a link or a
     * file that is not a picture behaves exactly as it did. Cancelled when there is,
     * because CKEditor would otherwise insert the picture as a data URI — which looks
     * right in this editor and is stripped by Gmail and Outlook on the way out.
     *
     * @param {object} event - CKEditor's paste or drop event
     * @returns {void}
     */
    onEditorFilesDropped(event) {
      const transfer = event?.data?.dataTransfer;
      const images = this.imagesFromTransfer(transfer);
      if (!images.length) {
        return;
      }
      // Cancelled whether or not this is the handler that ends up inserting: what
      // cancelling prevents is CKEditor putting the picture in as a data URI, which
      // looks right here and is stripped by Gmail and Outlook on the way out.
      event.cancel();
      if (this.claimImages(transfer)) {
        images.forEach(image => this.insertInlineImage(image));
      }
    },
    /**
     * Claims a transfer's pictures, or reports that another handler already has them.
     * <p>
     * One dropped picture reaches this component up to three ways: CKEditor's drop event,
     * the paste its own drop handling spawns out of that drop, and the browser's drop on
     * the editable. Which of them fire, and in what order, differs by browser and by
     * which plugins are loaded -- so rather than reason about that, all three claim here
     * and the transfer they share carries the answer. Marking the transfer rather than a
     * component field keeps it to the one drop: the mark cannot outlive the object it is
     * written on.
     *
     * @param {DataTransfer} transfer - a native DataTransfer, or CKEditor's wrapper
     * @returns {boolean} true for the first caller, false for the ones after it
     */
    claimImages(transfer) {
      // CKEditor's wrapper and the browser's event hold the same native transfer, so
      // that is what carries the mark -- the wrapper only when there is no native one.
      const claimed = transfer.$ ?? transfer;
      if (claimed.emailInlineImagesTaken) {
        return false;
      }
      claimed.emailInlineImagesTaken = true;
      return true;
    },
    /**
     * Puts one picture in the message, once the draft is holding it.
     * <p>
     * Stored first and inserted after, rather than shown immediately and re-pointed
     * when the upload lands. The instant preview was the nicer of the two and it is
     * not what survives here: CKEditor's image widget serialises an image from its own
     * data, not from the DOM, and filters attributes it does not recognise off the tag.
     * A placeholder marked with a data attribute would lose its marker, and a src
     * swapped underneath the widget would not reach getData() -- so the message would
     * keep the browser-local copy and reach the recipient as a broken frame, or as a
     * data URI that Gmail strips. Waiting is visible; that is not.
     * <p>
     * The wait is covered by the same marker the drop target uses, so the editor says
     * what it is doing instead of appearing to have swallowed the picture.
     *
     * @param {File} file - the dropped or pasted image
     * @returns {void}
     */
    async insertInlineImage(file) {
      if (this.scheduledEdit) {
        // A picture in the text is a file stored on the draft first, which a scheduled
        // mail being edited does not take before its update.
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.scheduled.noInlineImage'), 'info');
        return;
      }
      const session = this.draftSession;
      this.storingImages++;
      try {
        const uploadId = this.$uploadService.generateRandomId();
        const resolvedId = await this.$uploadService.upload(file, uploadId);
        const stored = await this.persistAttachment({
          uploadId: resolvedId,
          name: file.name || 'image',
          mimeType: file.type,
          size: file.size,
        });
        const editor = this.$refs.emailContent && this.$refs.emailContent.editor;
        if (!stored || !stored.id || !editor || session !== this.draftSession) {
          return;
        }
        const source = this.$emailConnectorMailBoxService.getDraftAttachmentUrl(session.localId, stored.id);
        editor.insertHtml(`<img src="${source}" alt="${file.name || ''}" style="max-width: 100%;">`);
        editor.fire('change');
      } catch (error) {
        // Nothing is put in the message: a picture the recipient could never load is
        // worse than one that visibly failed to arrive.
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.content.addImageError'), 'error');
      } finally {
        this.storingImages--;
      }
    },
    /**
     * The ids of the stored files a body points at, which is what makes a picture
     * inline rather than an attachment. Read from the text because the text is where
     * the answer lives: delete the picture from the message and it stops being inline,
     * with nothing to keep in step.
     *
     * @param {string} body - the message body
     * @returns {Set} the stored attachment ids the body references
     */
    inlinedAttachmentIds(body) {
      const ids = new Set();
      if (!body) {
        return ids;
      }
      const pattern = /\/email-box\/drafts\/[^/"']+\/attachments\/(\d+)/g;
      let match = pattern.exec(body);
      while (match) {
        ids.add(Number(match[1]));
        match = pattern.exec(body);
      }
      return ids;
    },
    /**
     * The files a draft carries, as the chips the composer shows.
     *
     * One mapping for the two ways a draft's files reach the screen — resuming a draft
     * and answering a forward — because they are the same chips: they carry an id and
     * no upload id, which is what tells every path apart. They are already on the server
     * side of the draft, so they are downloaded from it, removed through it, and left
     * out of the send payload, since the send path reads them off the row itself.
     *
     * @param {object} draft - the draft as stored
     * @returns {Array} the chips
     */
    storedAttachmentChips(draft) {
      // A picture dropped into the text is a stored file like any other, so it arrives
      // here with the rest. Left in, the recipient's screenshot would be offered twice:
      // once where the sentence needs it and once as a paperclip. The body is the only
      // record of which is which -- deliberately, see the send path.
      const inlined = this.inlinedAttachmentIds(draft?.content?.body);
      const files = (draft?.content?.attachments || []).filter(attachment => !inlined.has(attachment?.id));
      return files.map((attachment, index) => ({
        key: `stored-${attachment.id || index}`,
        id: attachment.id,
        name: attachment.name,
        title: attachment.name,
        mimeType: attachment.mimeType,
        mimetype: attachment.mimeType,
        size: attachment.size || 0,
        uploadId: null,
        uploading: false,
        stored: true,
      }));
    },
    /**
     * Names the files of the forwarded message that are NOT on the forward.
     *
     * Said out loud, and naming them, because the alternative is the defect this whole
     * change is about: a sender who believes the files went with their forward. Which
     * ones matters — "two files were left behind" does not tell them whether the one
     * that mattered is among them.
     *
     * @param {Array} names - the names of the files that were not attached
     * @returns {void}
     */
    notifyFilesLeftBehind(names) {
      if (!names?.length) {
        return;
      }
      this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.forward.attach.leftBehind', {
        0: names.join(', '),
      }), 'warning');
    },
    /**
     * Reopens a draft the user saved earlier — from the Drafts folder, or from the
     * conversation it sits at the bottom of.
     *
     * Everything about the draft's identity (its Message-ID, the parent it replies
     * to, the conversation it belongs to) stays on the server side and is left
     * strictly alone here. All the composer sends back is the local id and the text,
     * which is why a resumed reply keeps its place in the thread without this code
     * having to know anything about threading.
     *
     * @param {object} draft - the stored draft
     * @returns {void}
     */
    resume(draft) {
      // A draft scheduled to be sent is frozen, and the server refuses every save of it:
      // it is edited through its own Edit (editScheduledEmail), never resumed as a draft.
      if (draft?.scheduled) {
        this.$root.$emit('alert-message', this.$t('emailConnector.scheduled.locked'), 'info');
        return;
      }
      const session = this.draftSession;
      if (this.newEmailDrawer && !session.closed && draft?.draftLocalId && draft.draftLocalId === session.localId) {
        // Already on screen, with what was typed since it was stored.
        return;
      }
      this.openOnDraft(draft);
    },
    /**
     * Opens the composer on a stored draft's text, recipients and files -- what resuming
     * a draft and editing a scheduled mail share.
     *
     * @param {object} draft - the stored draft
     * @param {boolean} scheduled - whether it is a scheduled mail about to be edited
     * @returns {void}
     */
    openOnDraft(draft, scheduled) {
      this.opening = null;
      this.leaveDraft();
      this.scheduledEdit = null;
      this.resumingScheduled = !!scheduled;
      // The files the draft was stored with, as chips the user can see and remove.
      this.attachments = this.storedAttachmentChips(draft);
      this.resetDraftTracking();
      this.title = this.$t('emailConnector.mailBox.newEmail.drawer.draft.title');
      this.to = this.toRecipients(draft.to);
      this.cc = this.toRecipients(draft.cc);
      this.bcc = this.toRecipients(draft.bcc);
      this.email.subject = draft.subject || '';
      this.email.content.body = draft.content?.body || '';
      // The draft's own read-receipt choice, never the default: it is what the user left
      // it with, a scheduled mail taken out of its schedule included (EXO-90435).
      this.readReceiptRequested = !!draft.readReceiptRequested;
      // The PARENT's id, not the draft's own. On a stored draft, mailHeaderId holds
      // the draft's own minted id and must never be sent back as a parent — that
      // would thread the draft against itself. What the composer needs here is what
      // the draft is a reply TO, so the send path keeps the conversation. The save
      // path ignores it anyway once the draft has an id (see saveDraft).
      this.email.mailHeaderId = draft.inReplyTo || null;
      this.draftSession.localId = draft.draftLocalId;
      this.draftSession.revision = draft.draftRevision || 0;
      this.draftSession.state = draft.draftState;
      this.draftSession.known = draftFingerprint(draft);
      this.seedDraftMailbox(draft);
      this.newEmailDrawer = true;
      this.$nextTick(() => this.measureEditorMaxHeight());
      this.$nextTick(() => {
        this.savedSignature = this.composeSignature();
        this.draftSession.readSignature = this.savedSignature;
      });
    },
    /**
     * The drawer's heading for the three ways it can be opened.
     *
     * @param {object} email - the message being replied to or forwarded, if any
     * @param {boolean} forward - whether this is a forward
     * @returns {string} the translated title
     */
    drawerTitle(email, forward) {
      if (forward) {
        return this.$t('emailConnector.mailBox.forwardEmail.drawer.title');
      }
      if (email) {
        return this.$t('emailConnector.mailBox.replyEmail.drawer.title');
      }
      return this.$t('emailConnector.mailBox.newEmail.drawer.title');
    },
    /**
     * Notes the shared mailbox the composer is opened from, whether the composer answers
     * a message there (a reply) or starts one (a new mail or a forward), and the name the
     * mail starts in (EXO-90583, PO decision Q-4): a reply starts in the owner's name, in
     * the more transparent shape they allow, when they allow one; anything else starts
     * in the user's own. The mail always goes out through the user's own mail server.
     * The owner is copied by default only when they would otherwise have no copy in
     * their Sent (Q-3, Q-6), and in their name with that copy filed the box is hidden.
     * Nothing in the user's own mailbox.
     *
     * @param {object} email - the message being answered, null for a new mail
     * @param {boolean} forward - whether this is a forward
     * @returns {void}
     */
    seedSharedMailbox(email, forward) {
      this.sharedMailbox = this.$emailConnectorMailBoxService.sharedMailboxState().current;
      this.mailboxDelegationId = this.sharedMailbox?.delegationId || null;
      this.sharedMailboxReply = !!this.sharedMailbox && !!email && !forward;
      // PO decision Q-4 (EXO-90583): a reply from the shared mailbox starts in the owner's
      // name when they allow it, in the more transparent shape they allow -- on their
      // behalf whenever that is usable (Q-1); a new mail or a forward starts in the
      // user's own. Always changeable in the band.
      const modes = this.identityModes;
      this.setIdentity(this.sharedMailboxReply && modes.length ? modes[0] : 'NONE');
    },
    /**
     * The name the mail goes out in (EXO-90583), and what follows from it: the
     * "Copy the owner" box -- ticked when the owner would otherwise have no copy, as
     * PO decisions Q-3 (the user's own name) and Q-6 (the owner's) both say; in the
     * owner's name with their copy filed the box is hidden and the owner not copied.
     * Re-applied on each change of name, as it is when the composer opens. A refusal
     * shown for the previous name is dropped.
     *
     * @param {String} mode - NONE, ON_BEHALF or AS
     * @returns {void}
     */
    setIdentity(mode) {
      this.sendMode = mode === 'ON_BEHALF' || mode === 'AS' ? mode : 'NONE';
      this.sendModeRefused = false;
      if (this.sharedMailbox) {
        this.setOwnerCopied(!this.sharedMailbox.sentCopy);
      }
    },
    /**
     * Sends the mail on screen in the user's own name, after the owner's mail server
     * refused it in theirs (EXO-90583): the same mail, one click.
     *
     * @returns {void}
     */
    sendAsSelf() {
      this.sendModeRefused = false;
      this.sendEmail();
    },
    /**
     * Reads the switcher's entries again after the server said the owner's name can no
     * longer be used as it was, so the band offers only what is left (EXO-90583).
     *
     * @returns {void}
     */
    reloadSharedMailbox() {
      const delegationId = this.mailboxDelegationId;
      const session = this.draftSession;
      this.$emailConnectorMailBoxService.loadSharedMailboxes()
        .then(() => {
          if (session === this.draftSession && delegationId === this.mailboxDelegationId) {
            this.sharedMailbox = this.sharedMailboxEntry(delegationId) || this.sharedMailbox;
          }
        })
        .catch(() => null);
    },
    /**
     * Takes the mailbox a stored draft belongs to from the draft itself (EXO-90595),
     * never from the switcher: a draft written in a shared mailbox stays that mailbox's
     * whatever mailbox the drawer shows now, and one of the user's own stays theirs.
     * Whether that mailbox is still shared is the server's word, asked here, not the
     * switcher's entries, which may not be loaded yet: shared, its band is the share's
     * switcher entry (the entries re-read when they do not hold it yet); no longer
     * shared, the warning says the draft cannot be sent from there. The Cc the draft was
     * saved with is left as it is.
     *
     * @param {object} draft - the stored draft
     * @returns {void}
     */
    seedDraftMailbox(draft) {
      const delegationId = draft?.sendDelegationId || null;
      this.mailboxDelegationId = delegationId;
      this.draftMailbox = null;
      this.sharedMailbox = this.sharedMailboxEntry(delegationId);
      this.sharedMailboxReply = !!draft?.inReplyTo;
      // The name the draft was left in (EXO-90584), never the default of a new mail: one
      // saved in the user's name comes back in theirs, one in the owner's in hers -- the
      // Cc the draft was saved with is left as it is. A draft that never said, or one of
      // the user's own mailbox, is in the user's own name.
      this.sendMode = delegationId && (draft?.sendMode === 'ON_BEHALF' || draft?.sendMode === 'AS') ? draft.sendMode : 'NONE';
      this.recordedSendMode = delegationId ? this.sendMode : null;
      this.sendModeRefused = false;
      this.reconcileDraftIdentity();
      if (!delegationId || !draft.draftLocalId) {
        return;
      }
      const session = this.draftSession;
      this.$emailConnectorMailBoxService.getDraftMailbox(draft.draftLocalId)
        .then(mailbox => {
          if (session !== this.draftSession) {
            return;
          }
          this.draftMailbox = mailbox;
          if (mailbox?.shared === false) {
            // An entry the switcher loaded before the share ended is not the truth.
            this.sharedMailbox = null;
            return;
          }
          if (mailbox?.shared && !this.sharedMailbox) {
            return this.$emailConnectorMailBoxService.loadSharedMailboxes().then(() => {
              if (session === this.draftSession) {
                this.sharedMailbox = this.sharedMailboxEntry(delegationId);
                this.reconcileDraftIdentity();
              }
            });
          }
        })
        .catch(() => null);
    },
    /**
     * A resumed draft in the owner's name that the band no longer offers (EXO-90584):
     * consent withdrawn or narrowed, switched off, refused by her mail server. It comes
     * back in the user's own name, and says so -- it is never sent in hers on the old
     * word. A scheduled mail being edited still records her name until its Update: the
     * change is a pending edit (see scheduledChanged), and the sentence says the mail is
     * not sent otherwise. Nothing is decided while the band's entry is not known yet: the
     * server checks the consent at the send anyway.
     *
     * @returns {void}
     */
    reconcileDraftIdentity() {
      if (!this.inOwnersName || !this.sharedMailbox || this.identityModes.includes(this.sendMode)) {
        return;
      }
      this.sendMode = 'NONE';
      const key = this.scheduledEdit || this.resumingScheduled
        ? 'emailConnector.mailBox.newEmail.drawer.scheduled.sendModeUnavailable'
        : 'emailConnector.mailBox.newEmail.drawer.draft.sendModeUnavailable';
      this.$root.$emit('alert-message', this.$t(key, { 0: this.sharedMailboxOwnerName }), 'warning');
    },
    /**
     * The name the mail goes out in, as a draft save or a send of a draft carries it
     * (EXO-90584): the band's choice for a mail of a shared mailbox, nothing for the
     * user's own mailbox, which has no owner to write in the name of.
     *
     * @returns {String} NONE, ON_BEHALF or AS; null for the user's own mailbox
     */
    draftSendMode() {
      return this.mailboxDelegationId ? this.sendMode : null;
    },
    /**
     * The server refused the name a schedule or a scheduled mail's edit was in
     * (EXO-90584): consent withdrawn or narrowed, switched off, not declared, refused by
     * the owner's mail server. Back to the user's own name, said, and nothing scheduled
     * or changed until the user tries again.
     *
     * @param {Object} error the refusal
     * @returns {Boolean} true when it was such a refusal, and handled
     */
    onScheduleIdentityRefused(error) {
      if (!this.inOwnersName || !error?.code?.startsWith?.('emailConnector.sendMode.')) {
        return false;
      }
      const owner = this.sharedMailboxOwnerName;
      this.setIdentity('NONE');
      this.reloadSharedMailbox();
      this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.schedule.sendModeUnavailable', { 0: owner }), 'warning');
      return true;
    },
    /**
     * The switcher's entry of a share, as it has it now.
     *
     * @param {Number} delegationId - the share, may be null
     * @returns {object} the entry, or null
     */
    sharedMailboxEntry(delegationId) {
      if (!delegationId) {
        return null;
      }
      const entries = this.$emailConnectorMailBoxService.sharedMailboxState().entries || [];
      return entries.find(entry => entry.delegationId === delegationId) || null;
    },
    /**
     * Copies the shared mailbox's owner, or stops copying them: a Cc chip added or
     * removed. An owner who is already a direct recipient stays one either way.
     *
     * @param {boolean} copied - whether the owner should get the mail
     * @returns {void}
     */
    setOwnerCopied(copied) {
      const owner = this.sharedMailbox?.ownerMailbox?.trim();
      if (!owner) {
        return;
      }
      const isOwner = recipient => recipient.address?.trim().toLowerCase() === owner.toLowerCase();
      if (copied && !this.ownerCopied) {
        this.cc = [...this.cc, { name: this.sharedMailbox.ownerFullName, address: owner }];
      } else if (!copied) {
        this.cc = this.cc.filter(recipient => !isOwner(recipient));
      }
    },
    /**
     * Fills To and Cc for the way the composer was opened: a new mail takes the
     * prefill hand-off, a reply answers the sender (everyone, on reply-all), and
     * a forward addresses nobody — the user chooses.
     *
     * @param {object} email - the message being replied to or forwarded, if any
     * @param {boolean} forward - whether this is a forward
     * @param {boolean} replyAll - whether the reply addresses everyone
     * @param {object} prefill - recipients to seed a new mail with
     * @returns {void}
     */
    seedRecipients(email, forward, replyAll, prefill) {
      if (!email) {
        if (prefill?.to?.length) {
          this.to = this.toRecipients(prefill.to);
        }
        return;
      }
      if (forward) {
        return;
      }
      this.to = email.replyTo?.length > 0
        ? this.toRecipients(email.replyTo)
        : this.toRecipients([email.sender]);
      if (replyAll) {
        this.cc = this.toRecipients([...(email.to || []), ...(email.cc || [])]
          .filter(item => item.address !== email.userEmail));
      }
      this.email.mailHeaderId = email.mailHeaderId;
    },
    /**
     * The quoted original that a forward opens with: a header block naming who
     * sent it, when, and to whom, then the message itself.
     *
     * @param {object} email - the message being forwarded
     * @returns {string} the composer's starting body
     */
    buildForwardedBody(email) {
      const bodyParts = [
        '<br><br>',
        this.$t('emailConnector.mailBox.forwardEmail.drawer.forwardedMessage'),
        '<br>',
        `${this.$t('emailConnector.mailBox.forwardEmail.drawer.from')} ${escapeHtml(email.sender.name?.trim())} &lt;${escapeHtml(email.sender.address?.trim())}&gt;`,
        '<br>',
        `${this.$t('emailConnector.mailBox.forwardEmail.drawer.date')} ${this.$emailConnectorMailBoxService.formatDateString(email.receivedDate, '', this.$t('emailConnector.mailBox.forwardEmail.drawer.date.at'), true)}`
      ];
      // One append per section: the break and the line it precedes are a single
      // thing, not two statements that happen to have to stay adjacent.
      if (email.subject) {
        bodyParts.push('<br>', `${this.$t('emailConnector.mailBox.forwardEmail.drawer.subject')} ${escapeHtml(email.subject)}`);
      }
      if (email.to?.length) {
        bodyParts.push('<br>', `${this.$t('emailConnector.mailBox.newEmail.drawer.to.label')} ${this.quotedRecipients(email.to)}`);
      }
      if (email.cc?.length) {
        bodyParts.push('<br>', `${this.$t('emailConnector.mailBox.newEmail.drawer.cc.label')} ${this.quotedRecipients(email.cc)}`);
      }
      // The message itself, made ready for the HTML editor: a plain-text original
      // keeps its line breaks (forwardedOriginalBody), as a reply's quote already does.
      bodyParts.push('<br><br><br>', markQuotedOriginal(forwardedOriginalBody(email.content?.body, email.content?.html)));
      return bodyParts.join('\n');
    },
    /**
     * One quoted recipient list for the forwarded header, name then mailto.
     *
     * @param {Array} recipients - the addressees to render
     * @returns {string} the comma-separated markup
     */
    quotedRecipients(recipients) {
      return recipients.map(item => `${escapeHtml(item.name?.trim())} <span>&lt;<a href="mailto:${escapeHtml(item.address?.trim())}">${escapeHtml(item.address?.trim())}</a>&gt;</span>`).join(', ');
    },
    measureEditorMaxHeight(previousHeight = null, attempt = 0) {
      // exo-drawer's opening transition isn't finished right after $nextTick, so we
      // re-sample every frame until the measurement settles. It has to be final before
      // <rich-editor> mounts (v-if): CKEditor's autogrow plugin captures auto-grow-max-height
      // once at creation and never re-reads it.
      const height = this.computeAvailableEditorHeight();
      if (height === previousHeight || attempt >= 30) {
        this.editorMaxHeight = height > 0 ? height : DEFAULT_EDITOR_MAX_HEIGHT;
        return;
      }
      requestAnimationFrame(() => this.measureEditorMaxHeight(height, attempt + 1));
    },
    computeAvailableEditorHeight() {
      const wrapperEl = this.$refs.editorWrapper;
      const drawerEl = this.$refs.newEmailDrawer?.$el;
      if (!wrapperEl || !drawerEl) {
        return 0;
      }
      const footerEl = drawerEl.querySelector('.drawerFooter');
      const footerHeight = footerEl ? footerEl.offsetHeight : 52;
      // toolbar renders below the editable area (toolbarPosition="bottom"), fixed 30px
      // height (platform-ui-skin CKEditor/Style.less .cke_bottom) — must be reserved too.
      const toolbarHeight = 30;
      const marginBottom = 16;
      const rawHeight = drawerEl.getBoundingClientRect().bottom - wrapperEl.getBoundingClientRect().top - toolbarHeight - footerHeight - marginBottom;
      // floor, not an exact-fit float: browser zoom rounds these rects to non-integer CSS
      // px, and a fractional overshoot here would trigger the drawer's own scrollbar too.
      return Math.floor(rawHeight);
    },
    /**
     * Turns whatever carries an address — a stored recipient, a sender, a
     * "compose to" hand-off — into the chip shape the recipient field speaks,
     * dropping the blanks and the duplicates a reply-all naturally produces.
     *
     * @param {Array} people - objects carrying an address, and maybe a name
     * @returns {Array} the recipient chips
     */
    toRecipients(people) {
      const seen = new Set();
      return (people || []).filter(person => person?.address?.trim())
        .map(person => ({
          // personName rather than the raw name, because this is the way IN: a reply
          // seeds its chips from the message it answers and a resumed draft from its
          // own stored row, so anything wrong with a name here is typed back into the
          // draft on the next autosave. A name that is the word null is dropped at the
          // door instead of being carried around and rendered.
          name: personName(person),
          address: person.address.trim(),
          avatarUrl: person.avatarUrl,
        }))
        .filter(person => {
          const key = person.address.toLowerCase();
          if (seen.has(key)) {
            return false;
          }
          seen.add(key);
          return true;
        });
    },
    /**
     * Closes and empties the composer, saving the draft on the way out.
     *
     * Closing saves rather than asking "are you sure you want to lose this?" — a
     * question that no longer has an honest answer once the words are being kept. It
     * is also the moment the draft is pushed to the mail server, which is the point
     * at which the user has most plainly finished for now.
     *
     * The drawer closes IMMEDIATELY, and the save and the conversation's reload happen
     * behind it: the words are already safe locally, and making someone watch an IMAP
     * round-trip they did not ask for would be the wrong trade. What the save must not
     * do is read the composer afterwards, since the lines below empty it — so it is
     * handed a snapshot taken first, and the draft's identity lives on the session
     * record rather than on fields this method clears.
     *
     * The session is deliberately NOT rotated here. Rotating it is how the composer
     * forgets a draft, and it belongs to opening the composer on something else (see
     * resetDraftTracking, called by open, resume and emptyComposer) — doing it here as
     * well would cut the closing save off from the very record it is about to write.
     *
     * @returns {void}
     */
    close() {
      this.cancelDraftTimers();
      this.flushDraft();
      this.to = [];
      this.cc = [];
      this.bcc = [];
      this.sharedMailbox = null;
      this.sharedMailboxReply = false;
      this.sendMode = 'NONE';
      this.sendModeRefused = false;
      this.recordedSendMode = null;
      this.resumingScheduled = false;
      this.mailboxDelegationId = null;
      this.draftMailbox = null;
      // Reset with its siblings: the content template is v-if'd, so the field is
      // destroyed here and rebuilt with term '' -- an initial value, which the
      // watcher does not report. Left behind, a stale pending term would render
      // Send enabled on the next, empty composer, where clicking it would hit
      // the empty-To guard and do nothing at all.
      this.pendingTo = '';
      this.pendingCc = '';
      this.pendingBcc = '';
      this.email.subject = '';
      this.email.content.body = '';
      this.email.mailHeaderId = null;
      this.email.attachments = [];
      this.attachments = [];
      this.editorMaxHeight = 0;
      this.quoteSource = null;
      this.quoteBaseline = null;
      this.scheduleMenu = false;
      this.scheduleMode = false;
      this.scheduledEdit = null;
      this.previousScheduledDate = null;
      this.moreOptionsMenu = false;
      this.readReceiptRequested = false;
      this.newEmailDrawer = false;
    },
    /**
     * The save a close fires: it stores what was on screen at the moment the drawer
     * closed, and then tells the conversation, whatever came of it.
     *
     * Three cases, and the middle one is the defect this exists for:
     *
     * - Something typed since the last save is stored, from the snapshot, so what is
     *   written is what the user was looking at rather than the emptied fields the
     *   close leaves behind a line later.
     *
     * - Nothing typed since the last save, but there IS a draft — already saved, or
     *   still being saved. That second half is the bug: a local autosave fires a
     *   second after the last keystroke and takes a moment to answer, and a close
     *   landing in that moment used to find no local id and no unsaved change and save
     *   NOTHING. The draft existed, nobody said so, and the conversation behind the
     *   composer went on showing no reply in progress until the user reopened it. A
     *   save in flight now counts as a draft, and the queue means this save runs after
     *   it and under the id it minted rather than creating a second draft of the same
     *   reply.
     *
     * - A composer holding only what a reply prefilled has nothing to save, and must
     *   not leave an empty draft behind.
     *
     * The conversation is told in every case where a draft exists — including when the
     * save failed, because the row may well have been written before whatever failed
     * did (production has produced exactly that: a stored draft whose response then
     * errored), and re-reading is the only way to find out. That announcement is what
     * makes the draft appear under the message it answers with nothing reopened by
     * hand.
     *
     * @returns {void}
     */
    flushDraft() {
      const session = this.draftSession;
      if (session.closed) {
        // Closing clears the flag the drawer is bound to, so the drawer can report
        // itself closed a second time; the draft is saved on the first of them.
        return;
      }
      session.closed = true;
      session.filesLeft = this.attachments;
      if (this.scheduledEdit) {
        // Closing an edit of a scheduled mail leaves it as it was: nothing is saved.
        return;
      }
      if (session.sending) {
        // The mail is on its way: a save would bring its draft back. Kept if it fails.
        session.left = this.snapshotDraft();
        return;
      }
      this.storeLeftText(session, this.snapshotDraft());
    },
    /**
     * Stores what a composer held when it was left.
     *
     * @param {object} session - its draft session
     * @param {object} snapshot - the composed state it held
     * @returns {void}
     */
    storeLeftText(session, snapshot) {
      const conflict = session.conflict;
      if (conflict) {
        // Left without choosing (EXO-98514): the draft keeps the other text, and the
        // user's becomes a draft of its own.
        this.keepAsNewDraft(session, conflict.asking ? snapshot : conflict.other.snapshot);
        if (conflict.asking) {
          return;
        }
      }
      const unsaved = session !== this.draftSession || snapshot.signature !== this.savedSignature || session.unsaved;
      if (snapshot.hasContent && (unsaved || session.localId || session.pending)) {
        this.storeDraft(session, snapshot, true, true);
      } else if (session.localId) {
        this.$root.$emit('refresh-email-box');
      }
    },
    /**
     * Everything a save needs, read off the screen in one go: the text as it stands,
     * the recipients as the chips they are, and the answers to "is there anything
     * here" and "has it changed since the last save".
     *
     * Taken as a snapshot because the save that matters most is fired by the close,
     * which empties these fields immediately afterwards and may open on another draft
     * before the request lands.
     *
     * @returns {object} the composed state, as a save consumes it
     */
    snapshotDraft() {
      return {
        subject: this.email.subject,
        // With its empty lines made visible (keepEmptyLines): the row is what a resumed
        // draft, a scheduled send and the Sent copy are built from.
        body: keepEmptyLines(this.shownBody()),
        // Names as well as addresses, unlike the send payload. A draft is read back
        // into these very fields when it is resumed, so what is not stored is what the
        // user sees disappear from a chip they typed. The send API has no use for them
        // — the mail server resolves nothing from a display name — but the draft row
        // is the composer's own memory of the state it was in.
        to: this.toDraftRecipients(this.to),
        cc: this.toDraftRecipients(this.cc),
        bcc: this.toDraftRecipients(this.bcc),
        // On a FIRST save this carries the PARENT's Message-ID, which is what makes a
        // draft reply join its conversation while it is still being written. On every
        // later save the server ignores it.
        parentMessageId: this.email.mailHeaderId,
        // Every save carries the choice: the server reads a missing value as "no", and
        // a draft saved without it would be sent without the receipt asked for.
        readReceiptRequested: this.readReceiptRequested,
        // The mailbox the draft belongs to, recorded by its first save (EXO-90595).
        mailboxDelegationId: this.mailboxDelegationId,
        // The name it goes out in, recorded by every save (EXO-90584).
        sendMode: this.draftSendMode(),
        hasContent: this.hasContent,
        signature: this.composeSignature(),
        // For a text kept as a draft of its own: where its files are, which ones, and the id
        // that draft is created under, so that asking twice keeps it once. The files of a
        // scheduled mail stay with it: only those added on screen follow its edits.
        draftLocalId: this.scheduledEdit?.draftLocalId || this.draftSession.localId,
        files: this.attachments.filter(attachment => !this.scheduledEdit || !attachment.stored)
          .map(chip => ({...this.fileOfChip(chip), chip})),
        newLocalId: newDraftLocalId(),
      };
    },
    /**
     * Keeps what an open composer holds, as closing it does, before another mail takes its
     * place.
     *
     * @returns {void}
     */
    leaveDraft() {
      if (this.newEmailDrawer) {
        this.cancelDraftTimers();
        this.flushDraft();
      }
    },
    /**
     * Throws the draft away, on the user's explicit say-so, and closes. Of a draft changed
     * elsewhere (EXO-98514), only the text on screen is thrown away: the user's own, set
     * aside, becomes a draft of its own, and a new text they did not open stays the draft's.
     *
     * The composer is emptied BEFORE the drawer closes, so the close handler finds
     * nothing to save and cannot resurrect what was just discarded.
     *
     * @returns {void}
     */
    discardDraft() {
      if (this.loading || this.scheduling) {
        return;
      }
      const session = this.draftSession;
      const conflict = session.conflict;
      const snapshot = this.snapshotDraft();
      this.emptyComposer();
      // A first save still in flight is about to create the draft: deleted after it.
      if (!session.localId && !session.pending || conflict?.asking) {
        this.close();
        return;
      }
      if (conflict) {
        // Deleted only once the kept text, and the files it took from it, are stored.
        this.close();
        this.keepAsNewDraft(session, conflict.other.snapshot)
          .then(kept => {
            if (kept) {
              this.deleteDiscarded(session, snapshot);
            }
          });
        return;
      }
      const emptied = this.draftSession;
      this.discarding = true;
      this.deleteDiscarded(session, snapshot).finally(() => {
        this.discarding = false;
        if (emptied === this.draftSession) {
          this.close();
        }
      });
    },
    /**
     * Deletes a draft the user discarded, as it was read here, and says so when it could
     * not be. One that EVA, or another window, wrote since is left in Drafts, and said
     * (EXO-98514): the user never saw that text.
     *
     * @param {object} session - the draft session, already off the screen
     * @param {object} snapshot - the text that was on screen
     * @returns {Promise<void>} resolved once deleted, or said
     */
    deleteDiscarded(session, snapshot) {
      const service = this.$emailConnectorMailBoxService;
      const discard = () => session.localId && service.deleteDraft(session.localId, session.revision);
      // After the writes in flight, whose answers move the revision read here.
      return session.queue.then(discard).catch(async error => {
        if (error?.code !== DRAFT_CHANGED_ELSEWHERE) {
          throw error;
        }
        // Moved by this composer's own request, a send refused after its text was stored:
        // deleted from there. Read by a save the server does not write, as elsewhere.
        const stored = await service.saveDraft(this.draftPayload(snapshot, session.localId, session.revision + 1), false);
        if (stored && !this.isOwnText(session, stored)) {
          throw error;
        }
        session.revision = stored?.draftRevision || session.revision;
        return stored && discard();
      }).then(() => {
        this.$root.$emit('refresh-email-box');
      }).catch(error => {
        if (error?.code === DRAFT_CHANGED_ELSEWHERE) {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.draft.changed.leftInDrafts'), 'info');
          this.$root.$emit('refresh-email-box');
          return;
        }
        document.dispatchEvent(new CustomEvent('alert-message', {detail: {
          alertType: 'error',
          alertMessage: this.$t('emailConnector.mailBox.newEmail.drawer.draft.discard.error'),
        }}));
      });
    },
    /**
     * Empties everything the composer holds and forgets the draft it was writing —
     * so that the close which follows finds nothing worth saving.
     *
     * @returns {void}
     */
    emptyComposer() {
      this.to = [];
      this.cc = [];
      this.bcc = [];
      this.email.subject = '';
      this.email.content.body = '';
      this.email.mailHeaderId = null;
      this.attachments = [];
      this.scheduledEdit = null;
      this.previousScheduledDate = null;
      this.readReceiptRequested = false;
      this.resetDraftTracking();
    },
    /**
     * Reacts to the user typing: schedules the local save that protects the words,
     * and restarts the much longer idle countdown that eventually pushes the draft
     * to the mail server.
     *
     * Restarting the push countdown on every change is what makes it mean "genuine
     * inactivity" rather than "every two minutes regardless".
     *
     * The push countdown is not armed at all while the draft carries a file. IMAP has
     * no update, so every push re-uploads the WHOLE message: on a draft with a 20 MB
     * attachment the idle push would send those 20 MB up again every couple of minutes
     * for as long as the composer stays open, for a copy nobody but the author is
     * reading. A draft with files is pushed when the drawer closes and when it is sent
     * — the two moments the user has plainly finished — and never in between.
     *
     * @returns {void}
     */
    onComposeChanged() {
      // editorEchoing: the editor handing the prefill back is not somebody typing,
      // and must not start the clock on a save (see onEditorReady).
      // A scheduled mail being edited is saved by its Update only: the server refuses
      // any save of it, and closing without a change must leave it untouched.
      if (!this.newEmailDrawer || this.savedSignature === null || this.editorEchoing || this.scheduledEdit
          || this.choosingDraftText || this.draftSession.sending) {
        return;
      }
      clearTimeout(this.localSaveTimer);
      this.localSaveTimer = setTimeout(() => this.saveDraft(false), LOCAL_SAVE_DEBOUNCE_MS);
      clearTimeout(this.serverPushTimer);
      this.serverPushTimer = this.attachments.length ? null
        : setTimeout(() => this.saveDraft(true), SERVER_PUSH_IDLE_MS);
    },
    /**
     * The editor has taken the prefill and gone live.
     *
     * CKEditor does not hand back what it was given. The value is run through
     * DOMPurify and the editor's own normalisation on the way in, and echoed
     * straight back out through v-model the moment the instance is ready — so the
     * body can come back subtly different from the string open() wrote. It hardly
     * showed while a reply opened empty, because an empty body survives any
     * normalisation unchanged. A reply that opens with a quoted block in it is a
     * different matter: one rewritten attribute is a change of the body, and the
     * close handler would read that change as something the user had written and
     * leave behind a draft of a reply they only glanced at.
     *
     * Whatever the editor made of the prefill is still the draft's starting point,
     * not an edit of it -- the body alone: a subject or a recipient typed while the
     * editor was starting is the user's, and stays to be saved (EXO-98514). The flag
     * keeps the echo from starting a save, and the re-stamp records what is now really on
     * screen as the thing to compare against.
     *
     * A macrotask rather than $nextTick, and this is the whole reason it is one: the
     * echo arrives through v-model and wakes the field watchers, and Vue runs those
     * on its own nextTick queue. A $nextTick registered here would be queued ahead
     * of them and would stamp the signature before the echo had been applied —
     * which is precisely the bug it exists to prevent.
     *
     * @returns {void}
     */
    onEditorReady() {
      // Captured, like every other deferred piece of work in this composer: by the
      // time the callback runs the drawer may have closed, or opened on another
      // message, and this editor's starting point is not that one's.
      const session = this.draftSession;
      this.bindInlineImageDrops();
      this.editorEchoing = true;
      setTimeout(() => {
        this.editorEchoing = false;
        if (this.newEmailDrawer && session === this.draftSession) {
          if (this.savedSignature !== '') {
            this.savedSignature = this.withShownBody(this.savedSignature);
          }
          if (!session.conflict?.asking) {
            session.readSignature = this.withShownBody(session.readSignature);
          }
          session.askedSignature = session.askedSignature && this.withShownBody(session.askedSignature);
          const editor = this.$refs.emailContent?.editor;
          const taken = !!this.quoteSource && !!editor;
          this.quoteBaseline = taken ? quotedOriginalOf(editor.getData()) : null;
          this.quoteBaselineReady = taken;
        }
      });
    },
    /**
     * Saves the draft, optionally pushing it to the mail server.
     *
     * Does nothing at all when nothing has changed since the last save — which is
     * what makes the close-and-push path free for a draft the user only looked at.
     * Never surfaced as an error to the user either: a failed autosave is not
     * something they asked for and cannot act on, and the text is still in front of
     * them.
     *
     * @param {boolean} push - whether to also upload the draft to the mail server
     * @returns {void}
     */
    saveDraft(push) {
      // Nor while the mail is going (EXO-98514): what is typed then is kept once it went, or
      // saved again as usual when it did not.
      if (this.scheduledEdit || this.choosingDraftText || this.draftSession.sending) {
        return;
      }
      const snapshot = this.snapshotDraft();
      if (!snapshot.hasContent || (snapshot.signature === this.savedSignature && !push)) {
        return;
      }
      this.storeDraft(this.draftSession, snapshot, push, false);
    },
    /**
     * Puts an uploaded file onto the draft, so it stops depending on this browser
     * session.
     *
     * A commons upload is a temporary file. A draft's whole point is to be there
     * tomorrow, so a draft whose files were uploads would resume showing chips that
     * resolve to nothing and would send with nothing attached. This hands the upload
     * to the server, which copies it into the platform's file store and answers with
     * the attachment as stored.
     *
     * There has to be a draft to attach to, and at the moment the first file lands
     * there often is not: the local id only exists once a save has come back with
     * one, and attaching a file to an empty composer is a perfectly ordinary way to
     * start a mail. So a draft is forced into existence first, through the same
     * queued save every other write goes through — which is also what makes this safe
     * against a save that is already in flight.
     *
     * The revision the server answers with is taken on board, because attaching is an
     * edit and the row has moved past what this composer believed. Without that, the
     * next autosave would arrive stale and be dropped, and the words typed since the
     * paperclip would sit unsaved until the one after it.
     *
     * @param {object} entry - the uploaded attachment, carrying its upload id
     * @returns {Promise} resolves with the stored attachment, or rejects
     */
    async persistAttachment(entry) {
      if (this.scheduledEdit) {
        // Kept as the upload it is: the scheduled mail takes it with its update.
        return null;
      }
      const session = this.draftSession;
      if (!session.localId) {
        await this.forceDraft(session);
      }
      if (!session.localId || session !== this.draftSession) {
        // No draft could be created, or the composer has moved on to another message
        // while this file was going up. Either way this file has nothing to belong to.
        throw new Error('No draft to attach to');
      }
      const draft = await this.enqueue(session, () => this.$emailConnectorMailBoxService.addDraftAttachment(session.localId, {
        uploadId: entry.uploadId,
        name: entry.name,
        mimeType: entry.mimeType,
        size: entry.size,
      }));
      this.applyDraftRevision(session, draft);
      const stored = (draft?.content?.attachments || []);
      return stored.length ? stored[stored.length - 1] : null;
    },
    /**
     * Takes a stored file off the draft. Same revision bookkeeping as attaching, for
     * the same reason: a detach is an edit.
     *
     * @param {object} entry - the stored attachment, carrying its own id
     * @returns {Promise} resolves once the file is off the draft
     */
    async unpersistAttachment(entry) {
      if (this.scheduledEdit) {
        // Taken off with the update, not now: closing without it keeps the file.
        if (entry?.id && !this.scheduledEdit.removedIds.includes(entry.id)) {
          this.scheduledEdit.removedIds.push(entry.id);
        }
        return;
      }
      const session = this.draftSession;
      if (!session.localId || !entry?.id) {
        return;
      }
      const draft = await this.enqueue(session, () => this.$emailConnectorMailBoxService.removeDraftAttachment(session.localId, entry.id));
      this.applyDraftRevision(session, draft);
    },
    /**
     * Creates the draft row this composer does not have one for yet, by running one
     * save through the session's own queue.
     *
     * Through the queue rather than around it, because that is what makes a draft's
     * local id exist exactly once: a save started here alongside one already in flight
     * would both carry no id, and the server would mint a second draft of one message.
     *
     * @param {object} session - the draft session to give an id to
     * @returns {Promise} resolves once the session has an id, or gave up
     */
    forceDraft(session) {
      const snapshot = this.snapshotDraft();
      this.storeDraft(session, snapshot, false, false);
      return session.queue;
    },
    /**
     * Takes on board a revision the server stepped without the composer asking — what
     * attaching and detaching do.
     *
     * The saved signature is deliberately left alone: the words on screen have not
     * changed, and clearing it would make the next pause re-save text that is already
     * stored.
     *
     * The answer is the whole draft: when its text is not the one this composer knows,
     * somebody else wrote it before the file (EXO-98514), and its revision is not taken --
     * the next save would replace a text nobody saw here -- but the draft read again.
     *
     * @param {object} session - the draft session
     * @param {object} draft - the draft as the server answered with it
     * @returns {void}
     */
    applyDraftRevision(session, draft) {
      if (!draft) {
        return;
      }
      if (session.known && !this.isOwnText(session, draft)) {
        this.readDraftIfNewer(session, draft.draftRevision);
        return;
      }
      if (draft.draftRevision) {
        session.revision = Math.max(session.revision, draft.draftRevision);
      }
      session.state = draft.draftState;
      if (session.files) {
        session.files = this.storedFiles(draft);
      }
    },
    /**
     * Runs a write of the draft behind those of the same session still in flight: each
     * reads the revision the one before it left, so a file and a save started together
     * are never taken for two writers.
     *
     * @param {object} session - the draft session
     * @param {Function} write - the write, answering a promise
     * @returns {Promise} the write's own result
     */
    enqueue(session, write) {
      const written = session.queue.then(write);
      session.queue = written.catch(() => null);
      return written;
    },
    /**
     * Writes one revision of a draft, behind whatever save of the same session is
     * still in flight.
     *
     * The queue is not caution about load, it is about identity: a draft's local id
     * exists only once a save has come back with it, so two saves in flight together
     * would both carry none, and the server would answer the second with a second
     * draft of the same reply. Chained, the later save reads the id the earlier one
     * minted — which is also what lets a close save under a draft whose first save has
     * not answered yet.
     *
     * Everything it writes goes to the session record it was given, and to the
     * composer only while that record is still the one on screen. A save that outlives
     * its composer session must not put its draft's id back into fields the next reply
     * is being typed into.
     *
     * @param {object} session - the draft session this save belongs to
     * @param {object} snapshot - the composed state to store
     * @param {boolean} push - whether to also upload the draft to the mail server
     * @param {boolean} closing - whether this is the save a close fired, which tells
     *          the conversation about its result whatever that result is
     * @returns {void}
     */
    storeDraft(session, snapshot, push, closing) {
      if (session === this.draftSession) {
        this.savedSignature = snapshot.signature;
      }
      session.pending++;
      const generation = session.generation;
      session.queue = session.queue.then(() => {
        // A text replaced on screen since, or put to the user's choice, is not saved.
        return generation === session.generation ? this.writeDraft(session, snapshot, push, closing) : null;
      }).catch(error => {
        // A first save naming a mailbox that is not the user's (EXO-90595) is said: no
        // later change can make it land.
        if (error?.code === 'emailConnector.drafts.save.mailboxNotFound') {
          this.$root.$emit('alert-message', this.$t(error.code), 'error');
        }
        if (closing && (session.unsaved || (session.maybeSent && !session.localId))) {
          // Stored nowhere at all: given back rather than let go.
          this.recoverText(session, {...snapshot, ...session.keepAs});
          return;
        }
        // Let the next change try again rather than pretending this one landed: a value no
        // text has, null being the composer that is not ready to save yet.
        if (session === this.draftSession) {
          this.savedSignature = '';
        }
      }).finally(() => {
        session.pending--;
        if (closing) {
          this.$root.$emit('refresh-email-box');
        }
      });
    },
    /**
     * Sends one save of the draft and takes its answer in. A save that was not written
     * because only the revision had moved -- a file added in another window -- is sent
     * once more from the revision that stands.
     *
     * @param {object} session - the draft session
     * @param {object} snapshot - the composed state to store
     * @param {boolean} push - whether to also upload the draft to the mail server
     * @param {boolean} closing - whether this is the save a close fired
     * @param {boolean} again - whether this is that second time
     * @returns {Promise<void>} resolved once the answer is taken in
     */
    async writeDraft(session, snapshot, push, closing, again) {
      if (session.keepAs && !session.localId) {
        const asked = this.keptText(snapshot);
        session.keepAs = {...session.keepAs, asked, newLocalId: asked === session.keepAs.asked ? session.keepAs.newLocalId : snapshot.newLocalId};
        const text = {...snapshot, ...session.keepAs};
        if (!this.isLeft(session)) {
          // Still going up: it stays a chip, and joins the draft by itself once there.
          text.files = text.files.filter(file => !file.uploading);
        }
        const kept = await this.storeAsNewDraft(text);
        await this.showKeptDraft(session, text, kept);
        this.sayTextKept(kept.notKept, kept.sentWithout, text.refusal);
        return;
      }
      const text = this.sinceKept(session, snapshot);
      const payload = this.draftPayload(text, session.localId, session.revision + 1);
      // Captured before the request: the answer is judged against what this session
      // believed a moment ago, and the assignment below is what replaces it.
      const previousState = session.state;
      session.sent.push(draftFingerprint(payload));
      const saved = await this.$emailConnectorMailBoxService.saveDraft(payload, push);
      if (!saved && closing && session.localId && text.signature !== session.readSignature) {
        // Deleted or sent elsewhere, and closed on words stored nowhere (EXO-98514). An
        // untouched text is not brought back. Kept: nothing of it is left to store.
        this.keepAsNewDraft(session, text);
        session.left = null;
      }
      if (!saved?.changedElsewhere) {
        this.applySavedDraft(session, saved, text, previousState, push, push && !closing);
        return;
      }
      const retry = this.onDroppedSave(session, text, saved, closing);
      if (retry && !again) {
        await this.writeDraft(session, text, push, closing, true);
      }
    },
    /**
     * A composed state as the save request carries it.
     *
     * @param {object} snapshot - the composed state (snapshotDraft)
     * @param {string} localId - the draft's local id, null for a first save
     * @param {number} revision - the revision to write
     * @returns {object} the payload
     */
    draftPayload(snapshot, localId, revision) {
      return {
        draftLocalId: localId,
        draftRevision: revision,
        mailHeaderId: localId ? null : snapshot.parentMessageId,
        subject: snapshot.subject,
        content: {body: snapshot.body},
        to: snapshot.to,
        cc: snapshot.cc,
        bcc: snapshot.bcc,
        readReceiptRequested: !!snapshot.readReceiptRequested,
        // On a FIRST save only, as the parent's id: the server records the mailbox then,
        // once it resolves as one of the user's own shares, and never moves it after.
        sendDelegationId: localId ? null : snapshot.mailboxDelegationId || null,
        // The name it goes out in, with every save: the user may change it until it is
        // sent, and the draft remembers the last one (EXO-90584).
        sendMode: snapshot.sendMode,
      };
    },
    /**
     * Takes in what the server made of a save.
     *
     * @param {object} session - the draft session the save belonged to
     * @param {object} saved - the draft as stored, or nothing when there is no such
     *          draft any more
     * @param {object} snapshot - the composed state that was stored
     * @param {string} previousState - what the session believed before this save
     * @param {boolean} push - whether this save was asked to reach the mail server,
     *          which is the only kind that can find out the account has no Drafts
     *          folder to reach
     * @param {boolean} announce - whether the conversation and the folder list should
     *          be re-read now (a close announces itself, so it does not ask here)
     * @returns {void}
     */
    applySavedDraft(session, saved, snapshot, previousState, push, announce) {
      if (!saved) {
        // The draft this session was writing is gone: sent or discarded from another
        // tab, or deleted in another mail client and reconciled away by the sync.
        // Forgetting the id is most of the reaction — what is still on screen belongs
        // to nothing now — but the saved signature has to be forgotten with it, or a
        // composer the user does not type into again would close believing it had
        // nothing to save, and the words in front of them would go. Cleared, the very
        // next save writes them as a new draft of their own, which is the only honest
        // answer when the two versions can no longer be reconciled.
        session.gone = !!session.localId;
        session.maybeSent = session.maybeSent || session.gone;
        session.localId = null;
        session.state = null;
        if (session.conflict?.asking) {
          // Nothing left to choose between: the user's text is the only one.
          session.conflict = null;
        }
        if (session === this.draftSession) {
          this.savedSignature = '';
          this.notifyDraftGone();
        }
        return;
      }
      session.localId = saved.draftLocalId;
      session.state = saved.draftState;
      session.revision = saved.draftRevision || session.revision + 1;
      session.known = draftFingerprint(saved);
      session.sent = [];
      session.unsaved = false;
      session.readSignature = snapshot.signature;
      if (session === this.draftSession) {
        this.notifyIfServerCopyGone(previousState, saved);
        if (push) {
          this.notifyIfLocalOnly(saved);
        }
      }
      if (announce) {
        this.$root.$emit('refresh-email-box');
      }
    },
    /**
     * Whether a stored state of the draft says what this composer read last, or asked to
     * store since -- a refused send leaves its text on the draft.
     *
     * @param {object} session - the draft session
     * @param {object} draft - the draft as the server answered it
     * @returns {boolean} true when nobody else's text is in it
     */
    isOwnText(session, draft) {
      const stored = draftFingerprint(draft);
      return stored === session.known || session.sent.includes(stored);
    },
    /**
     * Takes in a save that was not written, the draft having changed since this composer
     * read it (EXO-98514): by EVA, or in another window. The answer carries the draft as
     * it stands. Neither text is ever dropped unseen: see {@link droppedSaveOutcome}.
     *
     * @param {object} session - the draft session the save belonged to
     * @param {object} snapshot - the composed state that was not stored
     * @param {object} stored - the draft as it stands
     * @param {boolean} closing - whether it was the save a close fired
     * @returns {boolean} whether to send the save once more
     */
    onDroppedSave(session, snapshot, stored, closing) {
      const closed = this.isLeft(session);
      const unchanged = snapshot.signature === session.readSignature;
      const outcome = droppedSaveOutcome({
        ownText: this.isOwnText(session, stored),
        untouched: unchanged && (closed || this.composeSignature() === session.readSignature),
        asking: !!session.conflict?.asking,
        closed,
        closing: !!closing,
      });
      if (outcome === DROPPED_SAVE.LEAVE) {
        return false;
      }
      if (outcome === DROPPED_SAVE.KEEP_AS_NEW) {
        this.keepAsNewDraft(session, snapshot);
        // Kept: nothing of it is left to store, and a send under way is not of this draft.
        session.left = null;
        session.generation++;
        return false;
      }
      session.revision = stored.draftRevision;
      session.state = stored.draftState;
      session.known = draftFingerprint(stored);
      session.sent = [];
      if (!closed) {
        session.files = this.storedFiles(stored);
        this.showFilesOf(this.shownBody());
      }
      if (outcome === DROPPED_SAVE.ADOPT) {
        // A text that is stored already is not written again for nothing.
        return !unchanged || !!closing;
      }
      session.generation++;
      this.cancelDraftTimers();
      if (outcome === DROPPED_SAVE.SHOW) {
        this.showDraftText(this.storedText(stored));
      } else if (outcome === DROPPED_SAVE.REFRESH) {
        const left = session.conflict.other.snapshot;
        if (left && left.signature !== session.readSignature) {
          // What the user changed in the new text just before going back to their own.
          this.keepAsNewDraft(session, left);
        }
        session.conflict.other = this.storedText(stored);
      } else {
        if (session.conflict) {
          // Written again while the user was editing the new text, with their first one
          // still aside: three texts, and the band chooses between two.
          this.keepAsNewDraft(session, session.conflict.other.snapshot);
        }
        session.conflict = {asking: true, other: this.storedText(stored)};
      }
      return false;
    },
    /**
     * A page's word that one of the user's drafts was written (EXO-98514), its own saves
     * included: the one on screen is read again when it is newer than what is shown.
     *
     * @param {CustomEvent} event - detail.message: {draftLocalId, draftRevision}
     * @returns {void}
     */
    onDraftChanged(event) {
      const changed = event?.detail?.message;
      const session = this.draftSession;
      if (!changed?.draftLocalId || changed.draftLocalId !== session.localId
          || !this.newEmailDrawer || this.scheduledEdit || this.loading || this.scheduling) {
        return;
      }
      this.readDraftIfNewer(session, Number(changed.draftRevision));
    },
    /**
     * Whether the composer was closed on a draft session, or opened on another mail.
     *
     * @param {object} session - the draft session
     * @returns {boolean} true when it is not on screen any more
     */
    isLeft(session) {
      return session.closed || session !== this.draftSession;
    },
    /**
     * Reads the draft again when it stands at a newer revision than the one this composer
     * knows, once the writes in flight answered -- the newer revision is often theirs.
     *
     * It is read by a save of what is on screen, from the revision known here: the draft
     * having moved past it, the server writes nothing and answers the draft as it stands,
     * which is then handled as any other save that was not written. For a mail being sent
     * from a composer left meanwhile, by a save of the text it held.
     *
     * @param {object} session - the draft session
     * @param {number} revision - the revision the draft is known to have reached
     * @returns {Promise<void>} resolved once read, or not needed
     */
    readDraftIfNewer(session, revision) {
      return this.enqueue(session, () => {
        const left = session.left;
        if (!left && this.isLeft(session) || !session.localId || !(revision > session.revision)) {
          return null;
        }
        return this.writeDraft(session, left || this.snapshotDraft(), false, !!left);
      }).catch(() => null);
    },
    /**
     * Every file of a draft as chips, the pictures of its text included.
     *
     * @param {object} stored - the draft as it stands
     * @returns {Array} the chips
     */
    storedFiles(stored) {
      return this.storedAttachmentChips({content: {attachments: stored.content?.attachments}});
    },
    /**
     * Puts the files the draft carries on screen, when they are not the ones shown. They
     * are the draft's, whichever of its two texts the user keeps: all of them leave with
     * it, so one that is not a picture of the text shown is listed (EXO-98514).
     *
     * @param {string} body - the body shown
     * @returns {void}
     */
    showFilesOf(body) {
      const inlined = this.inlinedAttachmentIds(body);
      const files = (this.draftSession.files || []).filter(file => !inlined.has(file.id));
      const shown = this.attachments.filter(attachment => attachment.id && !attachment.uploading).map(attachment => attachment.id);
      if (files.length !== shown.length || files.some(file => !shown.includes(file.id))) {
        this.attachments = [...files, ...this.attachments.filter(attachment => !attachment.id || attachment.uploading)];
      }
    },
    /**
     * What a stored draft says, as the composer's fields hold it.
     *
     * @param {object} stored - the draft
     * @returns {object} the fields' values
     */
    storedText(stored) {
      return {
        to: this.toRecipients(stored.to),
        cc: this.toRecipients(stored.cc),
        bcc: this.toRecipients(stored.bcc),
        subject: stored.subject || '',
        body: stored.content?.body || '',
        readReceiptRequested: !!stored.readReceiptRequested,
        sendMode: this.mailboxDelegationId && (stored.sendMode === 'ON_BEHALF' || stored.sendMode === 'AS') ? stored.sendMode : 'NONE',
      };
    },
    /**
     * What is on screen, to be put back later, with the snapshot that can store it.
     *
     * @returns {object} the fields' values and their snapshot
     */
    shownText() {
      return {
        to: this.to,
        cc: this.cc,
        bcc: this.bcc,
        subject: this.email.subject,
        body: this.shownBody(),
        readReceiptRequested: this.readReceiptRequested,
        sendMode: this.sendMode,
        snapshot: this.snapshotDraft(),
      };
    },
    /**
     * Replaces the text on screen. The editor reads its value once, when it starts, so it
     * is started again on the new one, as reopening the draft would do; what it makes of
     * it is not the user typing (onEditorReady).
     *
     * @param {object} text - the fields' values
     * @returns {void}
     */
    showDraftText(text) {
      const session = this.draftSession;
      this.cancelDraftTimers();
      this.savedSignature = null;
      this.quoteSource = null;
      this.quoteBaseline = null;
      this.quoteBaselineReady = false;
      this.to = text.to;
      this.cc = text.cc;
      this.bcc = text.bcc;
      this.email.subject = text.subject;
      this.email.content.body = text.body;
      this.readReceiptRequested = text.readReceiptRequested;
      this.sendMode = text.sendMode;
      if (session.files) {
        this.showFilesOf(text.body);
      }
      this.editorMaxHeight = 0;
      this.$nextTick(() => {
        if (!this.newEmailDrawer || session !== this.draftSession || session.closed) {
          return;
        }
        this.savedSignature = this.composeSignature();
        if (!session.conflict?.asking) {
          session.readSignature = this.savedSignature;
        }
        this.measureEditorMaxHeight();
      });
    },
    /**
     * "Show the new text" and "Back to my text" (EXO-98514): puts the other text on screen
     * and keeps the one that was there aside. The new text is the draft's, so it is saved
     * and sent as usual while it is shown; the user's own waits.
     *
     * @returns {void}
     */
    switchDraftText() {
      const session = this.draftSession;
      const conflict = session.conflict;
      if (!conflict) {
        return;
      }
      if (!conflict.asking) {
        // What was changed in the new text is the draft's: stored before leaving it.
        this.saveDraft(false);
      }
      const shown = this.shownText();
      session.conflict = {asking: !conflict.asking, other: shown};
      this.showDraftText(conflict.other);
      // The button clicked is gone with the choice it offered: the focus goes to the next.
      this.$nextTick(() => this.$refs[conflict.asking ? 'backToMyText' : 'showNewText']?.$el?.focus?.());
    },
    /**
     * "Keep my text" (EXO-98514): the text on screen becomes the draft's, from the
     * revision that carried the other one. Written elsewhere once more meanwhile, the
     * save is refused and the user asked again.
     *
     * @returns {void}
     */
    keepMyText() {
      this.draftSession.conflict = null;
      this.savedSignature = null;
      this.saveDraft(false);
      this.$nextTick(() => this.$refs.emailContent?.editor?.focus?.());
    },
    /**
     * Stores a text of the user's as a draft of its own, when the draft it was written in
     * keeps another (EXO-98514), and says so once it is stored. A text that cannot be
     * stored is said too, and never let go: put back in the composer when it is closed,
     * else tried again until it is stored.
     *
     * @param {object} session - the draft session it was written in
     * @param {object} snapshot - the composed state to store
     * @param {boolean} again - whether a first failure was said already
     * @returns {Promise<boolean>} whether it is stored, every file of it included
     */
    async keepAsNewDraft(session, snapshot, again) {
      if (!snapshot?.hasContent) {
        return true;
      }
      try {
        const {notKept, sentWithout} = await this.storeAsNewDraft(snapshot);
        this.sayTextKept(notKept, sentWithout, snapshot.refusal);
        return !notKept.length;
      } catch (e) {
        this.recoverText(session, snapshot, again);
        return false;
      }
    },
    /**
     * Says that a text of the user's was stored as a draft of its own, and the files it does
     * not have, in one message: a second one would take the place of the first.
     *
     * @param {Array} notKept - the names of those files, may be empty
     * @param {boolean} sentWithout - whether they were added to a scheduled mail that went out
     *          without them: said with the files, or the user could send it twice
     * @param {string} refusal - why that mail could not take the text, when it is being sent
     *          or may have been: said first, for the same reason
     * @returns {void}
     */
    sayTextKept(notKept, sentWithout = false, refusal = '') {
      if (sentWithout) {
        const scheduled = 'emailConnector.mailBox.newEmail.drawer.scheduled';
        this.sayOfText(`${scheduled}.sentWithoutFile`, 'warning', notKept, this.$t(`${scheduled}.alreadySent`));
        this.$root.$emit('refresh-email-box');
        return;
      }
      const key = 'emailConnector.mailBox.newEmail.drawer.draft.changed';
      this.sayOfText(notKept.length ? `${key}.keptWithoutFiles` : `${key}.keptAsNew`, notKept.length || refusal ? 'warning' : 'info', notKept, refusal);
      this.$root.$emit('refresh-email-box');
    },
    /**
     * Says what became of a text of the user's. To the page, not to the composer, which may
     * be closed by then.
     *
     * @param {string} key - the message
     * @param {string} alertType - its type
     * @param {Array} names - the files it names, each said once
     * @param {string} before - what is said before it, in the same message: closed by a full
     *          stop when it has none
     * @returns {void}
     */
    sayOfText(key, alertType, names = [], before = '') {
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType,
        alertMessage: [before.replace(/[^.!?]$/, '$&.'), this.$t(key, {0: [...new Set(names)].join(', ')})].filter(Boolean).join(' '),
      }}));
    },
    /**
     * Gives back a text that could not be stored, and says so: in the composer when nothing
     * is open in it, else by trying again later. Put back, it is a new mail: the files stay
     * with the draft they are on, and are named to the user.
     *
     * @param {object} session - the draft session it was written in
     * @param {object} snapshot - the composed state
     * @param {boolean} again - whether the failure was said already
     * @returns {void}
     */
    recoverText(session, snapshot, again) {
      const busy = this.newEmailDrawer || this.opening;
      const names = busy ? [] : this.namesOfFiles(snapshot);
      if (names.length) {
        this.sayOfText('emailConnector.mailBox.newEmail.drawer.draft.changed.reopenedWithoutFiles', 'error', names, snapshot.refusal);
      } else if (!again) {
        this.sayOfText('emailConnector.mailBox.newEmail.drawer.draft.changed.notKept', 'error', [], snapshot.refusal);
      }
      if (busy) {
        setTimeout(() => this.keepAsNewDraft(session, snapshot, true), KEEP_AGAIN_MS);
        return;
      }
      this.openOnDraft({
        to: snapshot.to,
        cc: snapshot.cc,
        bcc: snapshot.bcc,
        subject: snapshot.subject,
        content: {body: withoutDraftPictures(snapshot.body)},
        readReceiptRequested: snapshot.readReceiptRequested,
        inReplyTo: snapshot.parentMessageId,
        sendDelegationId: snapshot.mailboxDelegationId,
        sendMode: snapshot.sendMode,
      });
      this.draftSession.unsaved = true;
      this.draftSession.maybeSent = session.maybeSent;
    },
    /**
     * Creates the draft of a text kept aside, with its files, in one request: the server
     * copies them and points the pictures at their copies. Tried again after a wait when it
     * fails, under the same id: a request whose answer was lost is not made twice. When the
     * server does not know the share as the user's, the draft is in their own mailbox; a
     * share that merely ended still takes it.
     *
     * @param {object} snapshot - the composed state to store
     * @returns {Promise<object>} {draft, notKept, sentWithout, copies}: the draft as stored,
     *          the names of the files it does not have, whether a mail already sent does not
     *          have them either -- a picture of its text it has --, and the id of each copy by the id of the file it
     *          is made from or by its upload id; rejected when the text is not stored after the last try
     */
    async storeAsNewDraft(snapshot) {
      const draft = {...this.draftPayload(snapshot, null, 1), draftLocalId: snapshot.newLocalId};
      // A file that was going up when the text was put aside may be on its draft by now.
      const all = snapshot.files.map(file => (file.uploading && file.chip ? this.fileOfChip(file.chip) : file));
      const files = all.filter(file => !file.uploading);
      const uploading = all.filter(file => file.uploading).map(file => file.name);
      const ask = async attempt => {
        try {
          return await this.$emailConnectorMailBoxService.keepAsNewDraft(draft, snapshot.draftLocalId, files, true);
        } catch (error) {
          if (error?.code === 'emailConnector.drafts.save.mailboxNotFound' && draft.sendDelegationId) {
            draft.sendDelegationId = null;
            draft.sendMode = null;
            return ask(attempt);
          }
          if (attempt >= KEEP_RETRIES_MS.length) {
            throw error;
          }
          await new Promise(resolve => setTimeout(resolve, KEEP_RETRIES_MS[attempt]));
          return ask(attempt + 1);
        }
      };
      const kept = await ask(0);
      // Only now: asked again after a lost answer, they had to be there still.
      files.filter(file => file.uploadId).forEach(file => {
        Promise.resolve(this.$uploadService.deleteUpload(file.uploadId)).catch(() => null);
      });
      const copies = kept.copies || {};
      const notKept = [...(kept.notKept || []), ...uploading];
      const added = files.filter(file => !copies[file.id || file.uploadId]).length + uploading.length;
      return {draft: kept.draft, notKept, sentWithout: !!snapshot.alreadySent && !!notKept.length && notKept.length <= added, copies};
    },
    /**
     * What a file on screen is asked for by, as it is now. One added from Documents has the
     * id of its document until it is stored.
     *
     * @param {object} chip - the file on screen
     * @returns {object} {id, uploadId, name, mimeType, uploading}
     */
    fileOfChip({id, uploadId, name, mimeType, uploading, stored}) {
      return {id: stored ? id : null, uploadId, name, mimeType, uploading};
    },
    /**
     * The names of the files a composed state had: its chips, and the pictures of its text.
     *
     * @param {object} snapshot - the composed state
     * @returns {Array} the names
     */
    namesOfFiles(snapshot) {
      const pictures = this.inlinedAttachmentIds(snapshot.body);
      return [
        ...snapshot.files.filter(file => !pictures.has(file.id)).map(file => file.name),
        ...[...pictures].map(() => 'image'),
      ];
    },
    /**
     * Refuses a send or a schedule whose draft was given another text, or put to the user's
     * choice, since they asked for it, or is gone: sent from another window, it would leave
     * twice.
     *
     * @param {object} session - the draft session it was asked in
     * @param {number} generation - the session's generation at the click
     * @returns {void}
     */
    requireTextAsked(session, generation) {
      if (session.gone) {
        throw new Error('The draft is gone');
      }
      if (generation !== session.generation || session.conflict?.asking) {
        throw Object.assign(new Error('The draft changed'), {code: DRAFT_CHANGED_ELSEWHERE});
      }
    },
    /**
     * What the user asks to send, taken whole at the click (EXO-98514): the mail leaves as
     * it was then, from its own draft, whatever the composer shows by the time it goes.
     *
     * @param {object} mail - the mail as the request carries it, revision aside
     * @returns {object} {session, generation, snapshot, mail}
     */
    askToSend(mail) {
      const session = this.draftSession;
      const snapshot = this.snapshotDraft();
      session.sending = true;
      session.gone = false;
      session.keptWithout = [];
      session.askedSignature = snapshot.signature;
      this.cancelDraftTimers();
      return {session, generation: session.generation, snapshot, mail};
    },
    /**
     * Sends or schedules what was asked from the revision the writes in flight leave, when
     * the draft was not given another text since (EXO-98514). The user's own text, when
     * they send the new one, is stored as a draft of its own first.
     * <p>
     * Refused because the draft moved, it is read again: moved by this composer's own
     * request -- a send refused after its text was stored, a save whose answer was lost --
     * it is asked once more from there; written by somebody else, it is not.
     *
     * @param {object} asked - what was asked (askToSend)
     * @param {Function} request - sends it, given the mail with its revision
     * @returns {Promise<object>} the server's answer
     */
    async sendTextAsked({session, generation, snapshot, mail}, request) {
      this.requireTextAsked(session, generation);
      if (!session.localId) {
        this.storeDraft(session, snapshot, false, false);
      }
      await session.queue;
      this.requireTextAsked(session, generation);
      if (session.keepAs && !session.localId) {
        // It may be a draft already, an answer having been lost: sent apart from it, the mail
        // would leave it in Drafts.
        throw new Error('The text is not stored');
      }
      if (session.keptWithout.length) {
        throw Object.assign(new Error('A file is missing'), {code: TEXT_NOT_KEPT, notKept: session.keptWithout});
      }
      const conflict = session.conflict;
      if (conflict) {
        // Off the session while it is stored, so that leaving does not store it twice.
        session.conflict = null;
        if (conflict.other.snapshot?.hasContent) {
          let notKept;
          try {
            notKept = (await this.storeAsNewDraft(conflict.other.snapshot)).notKept;
            this.sayTextKept(notKept);
          } catch (e) {
            session.conflict = session.conflict || conflict;
            this.sayOfText('emailConnector.mailBox.newEmail.drawer.draft.changed.notKept', 'error');
            throw Object.assign(new Error('The text aside is not stored'), {code: TEXT_NOT_KEPT});
          }
          if (notKept.length) {
            // The text is kept: asked again, the mail goes.
            throw Object.assign(new Error('A file is missing'), {code: TEXT_NOT_KEPT, notKept});
          }
          this.requireTextAsked(session, generation);
        }
      }
      const ask = () => {
        const next = {...mail, draftRevision: session.revision + 1};
        if (session.kept?.draftLocalId === session.localId) {
          // Asked before its text was kept as this draft, which has the files by now.
          next.content = {...mail.content, body: this.withPicturesMoved(session, mail.content?.body)};
          next.attachments = (mail.attachments || []).filter(attachment => !session.taken.includes(attachment.uploadId));
        }
        session.sent.push(draftFingerprint(next));
        return request(next);
      };
      try {
        return await ask();
      } catch (error) {
        if (error?.code !== DRAFT_CHANGED_ELSEWHERE) {
          throw error;
        }
        await this.readDraftIfNewer(session, session.revision + 1);
        this.requireTextAsked(session, generation);
        return ask();
      }
    },
    /**
     * Whether the user wrote after the click: the subject, the text and the recipients are
     * compared, since the name it goes out in may be set by the composer itself.
     *
     * @param {object} session - the draft session it was asked in
     * @param {string} signature - the signature of the text it holds now
     * @returns {boolean} true when the words are no longer those asked
     */
    isTypedSinceAsked(session, signature) {
      const words = of => JSON.stringify(JSON.parse(of).slice(0, 5));
      return words(signature) !== words(session.askedSignature);
    },
    /**
     * A mail that went: the composer is emptied and closed when it is still on it, and left
     * alone when the user is writing another one. Words typed after the click are not in the
     * mail: they are kept as a new draft.
     *
     * @param {object} asked - what was sent (askToSend)
     * @returns {void}
     */
    closeSent({session}) {
      const last = session.left || (this.isLeft(session) ? null : this.snapshotDraft());
      if (last && this.isTypedSinceAsked(session, last.signature)) {
        this.keepAsNewDraft(session, last);
      }
      session.sending = false;
      session.left = null;
      if (session === this.draftSession) {
        // Forgotten before the close, so the close finds nothing to save back.
        this.emptyComposer();
        this.close();
      }
    },
    /**
     * A mail that did not go. The composer is given back to the user when it is still on
     * it; left meanwhile, what it held is stored as leaving it would have, and the user is
     * told the mail did not go, with the files missing on the text kept first, if any.
     *
     * @param {object} session - the draft session it was asked in
     * @param {string} message - the message to tell it with
     * @param {object} error - why it did not go
     * @returns {boolean} true when the composer was left, and everything said
     */
    onNotSent(session, message, error) {
      session.sending = false;
      if (session === this.draftSession) {
        this.loading = false;
        this.scheduling = false;
      }
      if (!this.isLeft(session)) {
        this.onComposeChanged();
        return false;
      }
      const left = session.left;
      session.left = null;
      if (left) {
        this.storeLeftText(session, left);
      }
      if (error?.notKept?.length) {
        this.sayOfText('emailConnector.mailBox.newEmail.drawer.draft.changed.keptWithoutFiles', 'error', error.notKept, this.$t(message));
      } else {
        this.$root.$emit('alert-message', this.$t(message), 'error');
      }
      return true;
    },
    /**
     * A send or a schedule stopped because the draft was written elsewhere (EXO-98514):
     * nothing went out. The draft is read again, and the band asks which text to keep; when
     * the user had written nothing of their own, the new text is on screen and they are
     * told why their mail did not go.
     *
     * @param {object} error - the refusal
     * @returns {boolean} true when it was that refusal, and handled
     */
    onDraftChangedRefusal(error) {
      if (error?.code === TEXT_NOT_KEPT) {
        // Said already; nothing went out, and no text is lost.
        return true;
      }
      if (error?.code !== DRAFT_CHANGED_ELSEWHERE) {
        return false;
      }
      const session = this.draftSession;
      this.readDraftIfNewer(session, error.status ? session.revision + 1 : 0).then(() => {
        if (session === this.draftSession && !session.conflict?.asking) {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.draft.changed'), 'info');
        }
      });
      return true;
    },
    /**
     * Tells the user, once per composer session, that their draft could not be put
     * on the mail server and lives only here — the honest answer for an account
     * whose mailbox has no Drafts folder, since we deliberately never create one.
     *
     * @param {object} saved - the draft as the server stored it
     * @returns {void}
     */
    notifyIfLocalOnly(saved) {
      if (saved.draftState === 'SYNCED' || this.localOnlyNotified) {
        return;
      }
      this.localOnlyNotified = true;
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'info',
        alertMessage: this.$t('emailConnector.mailBox.newEmail.drawer.draft.localOnly'),
      }}));
    },
    /**
     * Tells the user their draft no longer exists — and, by saying so while their
     * text is still on screen, that nothing of theirs has been lost.
     *
     * Only while the composer is actually open on something. The same answer comes
     * back for an autosave that was in flight when the user pressed Send, and
     * congratulating someone on a mail they have just sent with a notice about a
     * missing draft would be noise about a non-event.
     *
     * @returns {void}
     */
    notifyDraftGone() {
      if (!this.newEmailDrawer || !this.hasContent) {
        return;
      }
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'info',
        alertMessage: this.$t('emailConnector.mailBox.newEmail.drawer.draft.goneElsewhere'),
      }}));
    },
    /**
     * Tells the user that the copy of this draft in their mailbox has been removed
     * somewhere else, while what they are typing is untouched.
     *
     * The signal is a state the composer cannot reach on its own: a draft it has
     * seen on the server (SYNCED, or DIRTY — uploaded once and typed into since)
     * answering LOCAL_ONLY. An ordinary edit of either keeps DIRTY, and a failed
     * push leaves the state alone, so this transition means one thing only — the
     * sync found the server copy gone and put the row back to "never uploaded" so
     * the next save re-uploads it. The user's version is not overwritten by any of
     * that; it wins, and the notice is how they learn their phone no longer has it.
     *
     * @param {string} previousState - what the composer believed before this save
     * @param {object} saved - the draft as the server stored it
     * @returns {void}
     */
    notifyIfServerCopyGone(previousState, saved) {
      if (saved.draftState !== 'LOCAL_ONLY' || (previousState !== 'SYNCED' && previousState !== 'DIRTY')
          || this.serverCopyGoneNotified) {
        return;
      }
      this.serverCopyGoneNotified = true;
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'info',
        alertMessage: this.$t('emailConnector.mailBox.newEmail.drawer.draft.serverCopyGone'),
      }}));
    },
    /**
     * A single string standing for everything a draft is made of, so "has this
     * changed" is one comparison rather than a scattering of dirty flags. The body is its
     * second part (withShownBody).
     *
     * @returns {string} the composed state's signature
     */
    composeSignature() {
      return JSON.stringify([
        this.email.subject || '',
        this.shownBody() || '',
        this.toAddresses(this.to),
        this.toAddresses(this.cc),
        this.toAddresses(this.bcc),
        !!this.readReceiptRequested,
        this.draftSendMode(),
      ]);
    },
    /**
     * A signature whose body is the one on screen, its other parts left as they were.
     *
     * @param {string} signature - a composed state's signature, null for none yet
     * @returns {string} the signature, that of the screen when there was none
     */
    withShownBody(signature) {
      const shown = this.composeSignature();
      if (!signature) {
        return shown;
      }
      const parts = JSON.parse(signature);
      parts[1] = JSON.parse(shown)[1];
      return JSON.stringify(parts);
    },
    /**
     * Forgets the draft this composer session was writing, by starting a session.
     * Called when the composer opens on something else, and when what it was holding
     * has been sent or discarded.
     *
     * A NEW record rather than a cleared one: a save of the previous session may still
     * be in flight, and it goes on writing to the object it was given — where it can
     * no longer put a stale id under the draft that is about to be typed here.
     *
     * @returns {void}
     */
    resetDraftTracking() {
      this.cancelDraftTimers();
      this.draftSession = newDraftSession();
      this.savedSignature = null;
      this.quoteSource = null;
      this.quoteBaseline = null;
      this.quoteBaselineReady = false;
      this.localOnlyNotified = false;
      this.serverCopyGoneNotified = false;
      // Of the mail before: it is sent on its own session.
      this.loading = false;
      this.scheduling = false;
    },
    /**
     * Stops the pending local save and the pending server push.
     *
     * @returns {void}
     */
    cancelDraftTimers() {
      clearTimeout(this.localSaveTimer);
      clearTimeout(this.serverPushTimer);
      this.localSaveTimer = null;
      this.serverPushTimer = null;
    },
    /**
     * Goes on without a subject, as the user confirmed -- for the text they were asked
     * about: when another took its place meanwhile (EXO-98514), they are told instead, and
     * nothing is done of a mail that is not on screen any more.
     *
     * @param {object} email - the payload the question was asked on
     * @returns {void}
     */
    sendWithoutSubject(email) {
      const {session, generation} = this.subjectAsked || {};
      if (!session || this.isLeft(session)) {
        return;
      }
      if (generation === session.generation) {
        this.sendEmail(email);
      } else {
        this.onDraftChangedRefusal({code: DRAFT_CHANGED_ELSEWHERE});
      }
    },
    /**
     * Asks before a text goes out as a new mail when its draft was found gone: sent from
     * another window, it would reach its recipients twice (EXO-98514). Asked until the user
     * says yes, the text being stored as a new draft meanwhile included.
     *
     * @param {string} okLabel - the key of the button that goes on
     * @param {Function} goOn - what the user asked for, run again on their yes
     * @returns {boolean} true when the question is asked, and nothing may go yet
     */
    askWhenGone(okLabel, goOn) {
      const session = this.draftSession;
      if (!session.maybeSent) {
        return false;
      }
      const generation = session.generation;
      // Once the no-subject question, which is the same popup, has closed: it does so in the
      // ticks after its answer.
      setTimeout(() => this.$root.$emit('open-no-subject-email-confirm-popup', null, {
        title: this.$t('emailConnector.mailBox.newEmail.drawer.draft.maybeSent.title'),
        message: this.$t('emailConnector.mailBox.newEmail.drawer.draft.maybeSent.message'),
        okLabel: this.$t(okLabel),
        onConfirm: () => {
          if (this.isLeft(session)) {
            return;
          }
          if (generation === session.generation) {
            session.maybeSent = false;
            goOn();
          } else {
            this.onDraftChangedRefusal({code: DRAFT_CHANGED_ELSEWHERE});
          }
        },
      }));
      return true;
    },
    /**
     * Sends what the composer holds, or re-sends the payload the no-subject
     * confirmation handed back. Nothing is sent from the composer while its schedule
     * card is open (EXO-90434).
     *
     * @param {object} email - a ready payload, or nothing to build one
     * @returns {void}
     */
    sendEmail(email) {
      // Never beside a schedule of the same draft in flight: one of the two would be
      // refused, and the user told something contradictory (EXO-90434).
      // Nor while the date and time card is open: Send is greyed out then, and nothing
      // else in the composer may send past it.
      // Nor while the user is asked which text of the draft to keep (EXO-98514).
      // Nor twice: a second press on Enter reaches a button that shows it is loading.
      if (this.draftSession.sending || this.scheduling || this.choosingDraftText || (this.scheduleMode && !email)) {
        return;
      }
      if (email) {
        this.email = email;
      }
      else {
        // Send is reachable while To holds uncommitted text, so that clicking it
        // blurs the field and commits the chip first. By the time we run, that
        // blur has happened -- so anything STILL pending is text the field
        // refused as an address, in any of the three rows. Refusing to send on
        // it covers both shapes of the same loss: no chip at all, and a chip
        // beside a rejected address ("alice@x.com, bad-address" sending to alice
        // alone, with the warning about the other half disappearing along with
        // the drawer). The field's own message stays on screen and explains it.
        if (!this.to.length || this.pendingTo || this.pendingCc || this.pendingBcc) {
          return;
        }
        this.addressMail();
        // Before the no-subject question, whose answer hands this very payload back.
        this.email.readReceiptRequested = !!this.readReceiptRequested;
        if (!this.email.subject) {
          this.subjectAsked = {session: this.draftSession, generation: this.draftSession.generation};
          this.$root.$emit('open-no-subject-email-confirm-popup', this.email);
          return;
        }
      }
      if (this.askWhenGone('emailConnector.mailBox.newEmail.drawer.confirmNoSubject.button.send', () => this.sendEmail(this.email))) {
        return;
      }
      // What the composer shows is what goes, whichever path built the payload: the
      // server reads a missing value as "no" (EXO-90435).
      this.email.readReceiptRequested = !!this.readReceiptRequested;
      this.addressMail();
      this.email.attachments = this.attachments
        .filter(attachment => attachment.uploadId)
        .map(attachment => ({
          uploadId: attachment.uploadId,
          name: attachment.name,
          mimeType: attachment.mimeType,
          size: attachment.size,
        }));
      this.loading = true;
      // Nothing may push a draft of a message that is about to be sent: the close
      // handler below would otherwise upload one, and showing someone a draft of a
      // mail they have already sent — and inviting them to send it twice — is worse
      // than any of the alternatives.
      this.cancelDraftTimers();
      // From a shared mailbox, the share is named so that its owner's Sent gets a copy
      // too (EXO-90551); the answer says whether it did. The mail's own mailbox, never
      // the switcher's: for a draft, the server checks it is the draft's (EXO-90595).
      const delegationId = this.mailboxDelegationId;
      // In the owner's name when the band says so (EXO-90583); the server checks it
      // against the owner's consent, on the mail's own share.
      const sendMode = delegationId && this.inOwnersName ? this.sendMode : null;
      this.sendModeRefused = false;
      // A draft goes out in the name it records, saved onto it with the text just before
      // the send (EXO-90584): the name travels in the draft, and no query parameter can
      // then disagree with it.
      this.email.sendMode = this.draftSendMode();
      // The body goes out formatted in the payload alone, never written back into the
      // composer's field: that field's watcher runs after the cancel above and would
      // start a save of a mail being sent, which on a never-saved mail leaves a draft
      // of it behind. A failed send also keeps on screen what the user typed.
      const outgoing = { ...this.email, content: { ...this.email.content, body: this.formatEmailBody(this.email.content.body) } };
      const asked = {
        ...this.askToSend(outgoing),
        delegationId,
        sendMode,
        owner: this.sharedMailboxOwnerName,
        // What the notice promised when the composer opened (Q-3): a copy in the owner's
        // Sent.
        ownerCopyPromised: !!this.sharedMailbox?.sentCopy,
      };
      if (this.undoSendable()) {
        this.sendWithUndo(asked, this.outgoingDraft());
      } else {
        this.transmit(asked);
      }
    },
    /**
     * Sends at once what was asked: from its draft when there is one, else as it is.
     *
     * @param {object} asked - what was asked (askToSend), with the mailbox and the name it
     *          goes out from
     * @returns {void}
     */
    transmit(asked) {
      const { session, mail: outgoing, delegationId, sendMode, owner, ownerCopyPromised } = asked;
      // Two send endpoints, and which one applies is decided by whether there is a
      // draft row behind this composer. There is one whenever the user paused for a
      // second, so this is the common path for anything longer than a one-liner. It
      // exists because sending a draft is not "send, then tidy up from the client":
      // the save, the send and the two removals have to happen in one order, on the
      // server, where a failure between them can be reasoned about.
      const send = session.localId || session.pending || session.conflict || session.gone || session.keepAs
        ? this.sendTextAsked(asked, mail => {
          return session.localId
            ? this.$emailConnectorMailBoxService.sendDraft(session.localId, mail, delegationId, null)
            : this.$emailConnectorMailBoxService.sendEmail(outgoing, delegationId, sendMode);
        })
        : this.$emailConnectorMailBoxService.sendEmail(outgoing, delegationId, sendMode);
      // Anything short of the owner's copy having been filed is said -- louder for a mail
      // in the owner's name, of which they then have no copy at all.
      send.then(result => {
        if (result?.ownerCopy === 'FAILED' || ownerCopyPromised && result?.ownerCopy !== 'FILED') {
          const key = sendMode
            ? 'emailConnector.mailBox.newEmail.drawer.send.ownerCopyFailed.inOwnersName'
            : 'emailConnector.mailBox.newEmail.drawer.send.ownerCopyFailed';
          this.$root.$emit('alert-message', this.$t(key, { 0: owner }), 'warning');
        } else {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.send.success'), 'success');
        }
        // Announced BEFORE the reload, and it is the ordering that matters: the mailbox
        // re-arms its watch on this, and the reload right after is the first poll of
        // that watch. The copy of this message is not in the Sent folder cache yet — the
        // server files it and the add-on re-reads that folder in the background — so the
        // list has to keep re-reading itself for a moment rather than once, now.
        this.$root.$emit('email-sent');
        this.$root.$emit('refresh-email-box');
        // The row and its server copy are already gone.
        this.closeSent(asked);
      }).catch(error => {
        if (this.onNotSent(session, 'emailConnector.mailBox.newEmail.drawer.send.error', error) || this.onDraftChangedRefusal(error)) {
          return;
        }
        // The owner's mail server refused the mail in their name (EXO-90583): nothing went
        // out, the mail stays, and the banner offers to send it in the user's own name --
        // never done without the user's click.
        if (sendMode && error?.code === 'emailConnector.sendMode.refusedByServer') {
          // The owner's name is no longer offered (the refusal is recorded): the band
          // says the mail now goes as the user, and the banner says why. Nothing is sent
          // until the user sends again.
          this.setIdentity('NONE');
          this.sendModeRefused = true;
          this.reloadSharedMailbox();
        } else if (sendMode && error?.code?.startsWith?.('emailConnector.sendMode.')) {
          // The owner's name can no longer be used as it was -- consent withdrawn or
          // narrowed, switched off, not declared: back to the user's own, said, and not
          // sent until the user sends again.
          this.setIdentity('NONE');
          this.reloadSharedMailbox();
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.send.sendModeUnavailable', { 0: owner }), 'warning');
        } else if (delegationId && error?.code?.startsWith?.('emailConnector.delegation.')) {
          // A share withdrawn while composing (EXO-90551): nothing went out, and retrying
          // cannot help -- say so rather than "try again". Whether to offer a send from
          // the user's own mailbox instead is a PO call, not made here.
          this.$root.$emit('alert-message', owner
            ? this.$t('emailConnector.mailBox.newEmail.drawer.send.sharedMailboxGone', { 0: owner })
            : this.$t('emailConnector.mailBox.sharedMailbox.composer.unshared'), 'error');
        } else if (error?.code === 'emailConnector.drafts.send.mailboxMismatch') {
          this.$root.$emit('alert-message', this.$t(error.code), 'error');
        } else {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.send.error'), 'error');
        }
      });
    },
    /**
     * Puts the recipients on screen on the mail to send, in place of those of an earlier
     * attempt. The send API takes plain addresses; the chips' names and avatars are the
     * field's business and stop here.
     *
     * @returns {void}
     */
    addressMail() {
      this.email.to = this.toAddresses(this.to);
      this.email.cc = this.toAddresses(this.cc);
      this.email.bcc = this.toAddresses(this.bcc);
    },
    /**
     * Whether what the composer holds can go through an Undo send (EXO-90837): the
     * server sends it later from its stored draft, so every file must already be on it.
     * A file still held as an upload -- one whose storing failed -- goes through the
     * immediate send instead, which carries it.
     *
     * @returns {boolean} true when nothing on screen would be left behind
     */
    undoSendable() {
      return !this.storingImages
        && !this.attachments.some(attachment => attachment.uploading || (attachment.uploadId && !attachment.stored));
    },
    /**
     * Sends what the composer holds with an Undo (EXO-90837), when the user did not turn
     * it off: the draft is created when there is none yet and the saves in flight are
     * waited for -- the schedule's own path -- then the server holds it for the user's
     * wait and sends it, whatever becomes of this tab. The composer closes at once, and
     * the snackbar offers the Undo for the wait. With the Undo off, the immediate send
     * runs, as before.
     *
     * @param {object} asked - what was asked (askToSend)
     * @param {object} held - the mail as a held send carries it
     * @returns {Promise<void>} resolved once held, sent, or refused
     */
    async sendWithUndo(asked, held) {
      const session = asked.session;
      let delay = 0;
      try {
        delay = (await this.$emailConnectorCommonService.getUndoSendSettings())?.delaySeconds || 0;
      } catch (e) {
        delay = 0;
      }
      if (delay <= 0) {
        this.transmit(asked);
        return;
      }
      try {
        const answer = await this.sendTextAsked({...asked, mail: held}, mail => {
          if (!session.localId) {
            throw new Error('No draft to send');
          }
          return this.$emailConnectorMailBoxService.sendDraftUndoable(session.localId, mail);
        });
        this.offerUndoSend(answer);
        this.closeSent(asked);
        this.$root.$emit('refresh-email-box');
      } catch (error) {
        if (error?.code === 'emailConnector.undoSend.off') {
          // Turned off in another tab since: sent at once, as the user now wants.
          this.transmit(asked);
          return;
        }
        if (!this.onNotSent(session, 'emailConnector.mailBox.newEmail.drawer.send.error', error)
            && !this.onDraftChangedRefusal(error) && !this.onScheduleIdentityRefused(error)) {
          this.$root.$emit('alert-message', this.$emailConnectorMailBoxService.scheduledErrorMessage(error, this,
            'emailConnector.mailBox.newEmail.drawer.send.error'), 'error');
        }
      }
    },
    /**
     * The snackbar of a mail sent with an Undo (EXO-90837): "Sending..." with Undo, for
     * the wait the server answered, which it starts once the draft is frozen, just
     * before it answers. The Undo is single-shot and closes the snackbar on
     * its click, as the move's does. Once the wait is over and nobody took the mail
     * back, the mailbox is told it went, so it watches Sent for its copy.
     *
     * @param {Object} held {draftLocalId, delaySeconds}, as the server answered
     * @returns {void}
     */
    offerUndoSend(held) {
      const delayMs = Math.max(0, (held?.delaySeconds || 0) * 1000);
      let undone = false;
      const announce = setTimeout(() => {
        if (!undone) {
          this.$root.$emit('email-sent');
          this.$root.$emit('refresh-email-box');
        }
      }, delayMs + UNDO_SENT_ANNOUNCE_MS);
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'success',
        alertMessage: this.$t('emailConnector.mailBox.newEmail.drawer.undoSend.sending'),
        alertLinkText: this.$t('emailConnector.mailBox.newEmail.drawer.undoSend.undo'),
        alertTimeout: Math.max(UNDO_SNACKBAR_MARGIN_MS, delayMs - UNDO_SNACKBAR_MARGIN_MS),
        alertLinkCallback: () => {
          if (undone) {
            return Promise.resolve(null);
          }
          undone = true;
          clearTimeout(announce);
          document.dispatchEvent(new CustomEvent('close-alert-message'));
          return this.undoSend(held.draftLocalId);
        },
      }}));
    },
    /**
     * Takes a mail sent with an Undo back (EXO-90837) and reopens it in the composer as
     * it was frozen: recipients, subject, body, files, the mailbox and the name it was
     * to go out in. A mail being written meanwhile is saved as a draft first, as closing
     * the composer would. Too late -- the mail is going or gone -- the user is told so.
     *
     * @param {String} draftLocalId the draft's local id
     * @returns {Promise<void>} resolved once reopened or refused
     */
    async undoSend(draftLocalId) {
      try {
        const draft = await this.$emailConnectorMailBoxService.undoSend(draftLocalId);
        this.openOnDraft(draft);
        this.$root.$emit('refresh-email-box');
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.undoSend.undone'), 'info');
      } catch (error) {
        if (error?.code === 'emailConnector.scheduled.uncertain') {
          // Its send was interrupted: it may have gone, and Scheduled lists it for the
          // user to decide.
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.undoSend.uncertain'), 'warning');
          this.$root.$emit('scheduled-emails-changed');
          return;
        }
        const tooLate = error?.status === 409 || error?.status === 404;
        this.$root.$emit('alert-message', this.$t(tooLate ? 'emailConnector.mailBox.newEmail.drawer.undoSend.tooLate'
          : 'emailConnector.mailBox.newEmail.drawer.undoSend.error'), tooLate ? 'info' : 'error');
        if (tooLate) {
          this.$root.$emit('email-sent');
        }
      }
    },
    /**
     * Opens the date and time card of the split Send button, from its caret menu.
     *
     * @returns {void}
     */
    openScheduleMode() {
      this.scheduleMenu = false;
      this.scheduleMode = true;
    },
    /**
     * Schedules what the composer holds to be sent at a date (EXO-90434).
     * <p>
     * The same checks as Send, in the same order: a recipient, nothing typed that the
     * fields refused as an address, a subject or the user's say-so, no file still going
     * up. Then one more that only a schedule needs: every file must already be on the
     * draft, since a scheduled mail is sent later from its stored row and a file held as
     * a session upload would silently not go with it.
     * <p>
     * A schedule needs a draft to freeze, so one is created when there is none yet, and
     * the saves still in flight are waited for, through the session's own queue -- the
     * same path the paperclip takes to give a file somewhere to live. The text on screen
     * travels with the request and is written onto the draft before it is frozen, exactly
     * as a send writes it before transmitting.
     *
     * @param {Number} scheduledDate the instant, epoch milliseconds
     * @param {String} timeZone the zone it was chosen in
     * @param {Boolean} noSubjectConfirmed whether the user already said to go on without
     *          a subject
     * @returns {Promise<void>} resolved once scheduled, refused or given up
     */
    async scheduleEmail(scheduledDate, timeZone, noSubjectConfirmed) {
      if (this.disabled || this.scheduling || this.loading) {
        return;
      }
      if (!this.to.length || this.pendingTo || this.pendingCc || this.pendingBcc) {
        // The field's own message says what is wrong with it; the card only hides it.
        this.scheduleMode = false;
        return;
      }
      if (!this.email.subject && !noSubjectConfirmed) {
        this.scheduleMode = false;
        const asked = this.draftSession;
        const generation = asked.generation;
        this.$root.$emit('open-no-subject-email-confirm-popup', null, {
          message: this.$t('emailConnector.mailBox.newEmail.drawer.confirmNoSubject.scheduleMessage'),
          okLabel: this.$t('emailConnector.mailBox.newEmail.drawer.confirmNoSubject.button.schedule'),
          onConfirm: () => {
            if (this.isLeft(asked)) {
              return;
            }
            if (generation === asked.generation) {
              this.scheduleEmail(scheduledDate, timeZone, true);
            } else {
              this.onDraftChangedRefusal({code: DRAFT_CHANGED_ELSEWHERE});
            }
          },
        });
        return;
      }
      if (this.storingImages || this.attachments.some(attachment => attachment.uploading || (attachment.uploadId && !attachment.stored))) {
        this.$root.$emit('alert-message', this.$t('emailConnector.scheduled.attachmentsNotStored'), 'warning');
        return;
      }
      if (this.askWhenGone('emailConnector.mailBox.newEmail.drawer.confirmNoSubject.button.schedule',
        () => this.scheduleEmail(scheduledDate, timeZone, true))) {
        this.scheduleMode = false;
        return;
      }
      this.scheduling = true;
      // No save may run after the draft is frozen: the server would refuse it, and the
      // user would be told about a failure of nothing they did.
      const asked = this.askToSend(this.outgoingDraft());
      const session = asked.session;
      try {
        const scheduled = await this.sendTextAsked(asked, mail => {
          if (!session.localId) {
            throw new Error('No draft to schedule');
          }
          return this.$emailConnectorMailBoxService.scheduleDraft(session.localId, mail, scheduledDate, timeZone);
        });
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.schedule.success', {
          0: this.$emailConnectorMailBoxService.formatScheduledDate(scheduled?.scheduledDate || scheduledDate,
            scheduled?.timeZone || timeZone),
        }), 'success');
        this.closeSent(asked);
        this.$root.$emit('scheduled-emails-changed');
        this.$root.$emit('refresh-email-box');
      } catch (error) {
        if (this.onNotSent(session, 'emailConnector.mailBox.newEmail.drawer.schedule.error', error)) {
          return;
        }
        this.scheduleMode = this.scheduleMode && error?.code !== DRAFT_CHANGED_ELSEWHERE;
        if (!this.onDraftChangedRefusal(error) && !this.onScheduleIdentityRefused(error)) {
          this.$root.$emit('alert-message', this.$emailConnectorMailBoxService.scheduledErrorMessage(error, this,
            'emailConnector.mailBox.newEmail.drawer.schedule.error'), 'error');
        }
      }
    },
    /**
     * The composed mail as a send or a schedule carries it: plain addresses, the body
     * with its quotes widened for mail clients, and no file -- a scheduled mail's files
     * are all on its draft, which is what it is sent from. Built as a copy, so a refused
     * request leaves the composer exactly as it was.
     *
     * @returns {Object} the payload
     */
    outgoingDraft() {
      return {
        mailHeaderId: this.email.mailHeaderId,
        to: this.toAddresses(this.to),
        cc: this.toAddresses(this.cc),
        bcc: this.toAddresses(this.bcc),
        subject: this.email.subject,
        content: { body: this.formatEmailBody(this.email.content.body) },
        attachments: [],
        // The server reads a missing value as "no" (EXO-90435).
        readReceiptRequested: !!this.readReceiptRequested,
        // The name it goes out in (EXO-90584): saved onto the draft before it is frozen,
        // and checked against the owner's consent then and when it goes out.
        sendMode: this.draftSendMode(),
      };
    },
    /**
     * Edits a scheduled mail, Outlook's way (EXO-90434): it opens in the composer and
     * stays scheduled. Nothing is saved while it is open -- the server refuses any save
     * of a scheduled draft -- so the edits live here until Update (or Send now, or a new
     * time) replaces the mail's content on the server in one step; closing without a
     * change sends no request at all.
     * <p>
     * The draft's whole row (recipients, text, files, threading) is the one the reader
     * already holds, handed over, or else read from its conversation: a scheduled draft
     * is listed in no folder, and the conversation read serves it whole.
     *
     * @param {Object} scheduled {draftLocalId, scheduledDate, timeZone, threadId, draft}:
     *          the mail to edit, and its full row when the caller holds it
     * @param {object} [asked] - the edit this one goes on from (askScheduledEdit): not
     *          opened when the user left it meanwhile
     * @returns {Promise<Boolean>} true once the composer is open or left, false when the mail
     *          could not be read (the user told, unless an answer to `asked` says it)
     */
    async editScheduledEmail(scheduled, asked) {
      const draftLocalId = scheduled?.draftLocalId;
      if (!draftLocalId) {
        return false;
      }
      let draft = scheduled.draft?.content ? scheduled.draft : null;
      if (!draft && scheduled.threadId) {
        try {
          const conversation = await this.$emailConnectorMailBoxService.getThreadByThreadId(scheduled.threadId, 'DRAFTS');
          draft = (conversation || []).find(email => email.draftLocalId === draftLocalId) || null;
        } catch (e) {
          draft = null;
        }
      }
      if (asked && this.isLeft(asked.session)) {
        return true;
      }
      if (!draft) {
        if (!asked) {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.scheduled.edit.notFound'), 'info');
        }
        return false;
      }
      if (asked) {
        this.keepTypedSinceAsked(asked);
      }
      this.openOnDraft(draft, true);
      this.title = this.$t('emailConnector.mailBox.newEmail.drawer.scheduled.title');
      this.scheduledEdit = {
        draftLocalId,
        scheduledDate: scheduled.scheduledDate || draft.scheduledDate || null,
        timeZone: scheduled.timeZone || draft.scheduledTimeZone || null,
        removedIds: [],
      };
      return true;
    },
    /**
     * The picker's check: a new time for the scheduled mail being edited, with the
     * edits; else the schedule of the mail being written.
     *
     * @param {Number} scheduledDate the instant, epoch milliseconds
     * @param {String} timeZone the zone it was chosen in
     * @returns {Promise<void>} resolved once done or refused
     */
    onScheduleConfirmed(scheduledDate, timeZone) {
      return this.scheduledEdit ? this.updateScheduled(scheduledDate, timeZone) : this.scheduleEmail(scheduledDate, timeZone);
    },
    /**
     * The edited mail as the update carries it: the text and recipients on screen, and
     * the files added on screen, as the uploads they still are.
     *
     * @returns {Object} the draft payload
     */
    scheduledEditPayload() {
      const revision = this.draftSession.revision;
      return {
        ...this.outgoingDraft(),
        // Which text was read: the server refuses the update of an older one (EXO-98514).
        draftRevision: revision ? revision + 1 : null,
        attachments: this.attachments
          .filter(attachment => attachment.uploadId)
          .map(attachment => ({
            uploadId: attachment.uploadId,
            name: attachment.name,
            mimeType: attachment.mimeType,
            size: attachment.size,
          })),
      };
    },
    /**
     * Replaces the scheduled mail's content with the edits, in one request the server
     * runs in one transaction -- and its date too when one is given (Change time...).
     * The mail stays scheduled. A mail that went out meanwhile (409), or whose schedule
     * is gone (404), keeps the edits as a new draft.
     *
     * @param {Number} scheduledDate a new instant, epoch milliseconds, or nothing to keep
     *          the date
     * @param {String} timeZone the zone it was chosen in, with a new instant
     * @returns {Promise<Object>} the scheduled mail as it now stands, or null when refused
     */
    async updateScheduled(scheduledDate, timeZone) {
      const edit = this.scheduledEdit;
      if (!edit || this.loading || this.disabled) {
        return null;
      }
      if (!this.to.length || this.pendingTo || this.pendingCc || this.pendingBcc) {
        this.scheduleMode = false;
        return null;
      }
      const asked = this.askScheduledEdit();
      try {
        const updated = await this.$emailConnectorMailBoxService.updateScheduledEmailContent(edit.draftLocalId,
          this.scheduledEditPayload(), edit.removedIds, scheduledDate || null, scheduledDate ? timeZone : null);
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.scheduled.updated', {
          0: this.$emailConnectorMailBoxService.formatScheduledDate(updated?.scheduledDate || scheduledDate || edit.scheduledDate,
            updated?.timeZone || timeZone || edit.timeZone),
        }), 'success');
        this.finishScheduledEdit(asked);
        return updated;
      } catch (error) {
        await this.onScheduledEditRefused(error, asked);
        return null;
      } finally {
        this.releaseScheduledEdit(asked);
      }
    },
    /**
     * What the user asks of the scheduled mail on screen, taken at the click: the answer is
     * for that mail, whatever the composer shows by the time it comes (EXO-98514).
     *
     * @returns {object} {session, snapshot}: the snapshot of the edits, null when there is
     *          none
     */
    askScheduledEdit() {
      this.loading = true;
      this.draftSession.askedSignature = this.composeSignature();
      return {
        session: this.draftSession,
        snapshot: this.scheduledChanged ? this.snapshotDraft() : null,
      };
    },
    /**
     * Gives the composer back once a request on a scheduled mail is answered, when it is
     * still on that mail.
     *
     * @param {object} asked - what was asked (askScheduledEdit)
     * @returns {void}
     */
    releaseScheduledEdit({session}) {
      if (session === this.draftSession) {
        this.loading = false;
      }
    },
    /**
     * Sends the scheduled mail now, as it stands on screen: the edits are written first,
     * in the same single step as Update, then the mail is sent, unless its text was changed
     * elsewhere since this composer read or wrote it (EXO-98514). The answer comes once the
     * mail server answered, which may take a moment.
     *
     * @returns {Promise<void>} resolved once sent, refused or given up
     */
    async sendScheduledNow() {
      const edit = this.scheduledEdit;
      if (!edit || this.loading) {
        return;
      }
      this.scheduleMenu = false;
      const asked = this.askScheduledEdit();
      if (asked.snapshot && !(await this.updateScheduledContentOnly(asked))) {
        return;
      }
      try {
        const result = await this.$emailConnectorMailBoxService.sendScheduledEmailNow(edit.draftLocalId,
          asked.session.revision);
        if (result?.status === 'SENT') {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.scheduled.sendNow.success'), 'success');
          this.$root.$emit('email-sent');
        } else if (result?.status === 'SCHEDULED') {
          this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.scheduled.sendNow.retryLater'), 'warning');
        } else {
          const line = this.$emailConnectorMailBoxService.scheduledStateLine(result);
          this.$root.$emit('alert-message', line?.reasonKey ? this.$t(line.key, { 0: this.$t(line.reasonKey) })
            : this.$t(line?.key || 'emailConnector.mailBox.scheduled.action.error'), 'error');
        }
        this.finishScheduledEdit(asked);
      } catch (error) {
        await this.onScheduledEditRefused(error, asked);
      } finally {
        this.releaseScheduledEdit(asked);
      }
    },
    /**
     * Writes the edits with the same date, and nothing else: what Send now needs first.
     * Once written there is nothing left to keep, and the mail as written is kept with what
     * was asked, to be read again if it does not go.
     *
     * @param {object} asked - what was asked (askScheduledEdit)
     * @returns {Promise<Boolean>} true once written, false when refused (the user told)
     */
    async updateScheduledContentOnly(asked) {
      const edit = this.scheduledEdit;
      try {
        asked.written = await this.$emailConnectorMailBoxService.updateScheduledEmailContent(edit.draftLocalId,
          this.scheduledEditPayload(), edit.removedIds, null, null);
        edit.removedIds = [];
        asked.session.revision = asked.written?.draftRevision || 0;
        asked.snapshot = null;
        return true;
      } catch (error) {
        await this.onScheduledEditRefused(error, asked);
        this.releaseScheduledEdit(asked);
        return false;
      }
    },
    /**
     * Has the Scheduled view and the folders read again after a done edit, and closes the
     * composer with nothing left to save -- when it is still on that mail: another one the
     * user is writing by now is left alone, and the words typed since are kept as a new
     * draft, as those typed after a send are (EXO-98514).
     *
     * @param {object} asked - what was asked (askScheduledEdit)
     * @returns {void}
     */
    finishScheduledEdit(asked) {
      this.$root.$emit('scheduled-emails-changed');
      this.$root.$emit('refresh-email-box');
      this.keepTypedSinceAsked(asked);
      if (asked.session === this.draftSession) {
        this.scheduleMode = false;
        this.emptyComposer();
        this.close();
      }
    },
    /**
     * Keeps as a new draft what was typed on a scheduled mail after the click, which the
     * request did not carry.
     *
     * @param {object} asked - what was asked (askScheduledEdit)
     * @returns {void}
     */
    keepTypedSinceAsked({session}) {
      if (!this.isLeft(session) && this.isTypedSinceAsked(session, this.composeSignature())) {
        this.keepAsNewDraft(session, this.snapshotDraft());
      }
    },
    /**
     * Says why an edit of a scheduled mail was refused. A mail that went out while the
     * composer was open (409), or whose schedule is gone (404), cannot take the edits:
     * they are kept as a new draft, and the user told so. So are edits made from an older
     * text than the one the mail now has (EXO-98514), and those of a mail the user left
     * before the answer. With no edit to keep, the composer is closed. Anything else leaves
     * it open on the edits, the reason said; edits written before a Send now that failed are
     * read again, for their files are the mail's by now.
     *
     * @param {Error} error the refusal
     * @param {object} asked - what was asked (askScheduledEdit)
     * @returns {Promise<void>} resolved once handled
     */
    async onScheduledEditRefused(error, asked) {
      const changed = error?.code === DRAFT_CHANGED_ELSEWHERE;
      const alreadySent = !changed && error?.status === 409;
      // Only when the server says so: a mail being sent may still fail.
      const surelySent = alreadySent && error.code === 'emailConnector.scheduled.sent';
      const refusal = alreadySent ? this.$emailConnectorMailBoxService.scheduledErrorMessage(error, this,
        'emailConnector.mailBox.newEmail.drawer.scheduled.updateError') : '';
      const lost = changed || error?.status === 409 || error?.status === 404;
      const sayReason = () => this.$root.$emit('alert-message', changed ? this.$t('emailConnector.mailBox.newEmail.drawer.draft.changed')
        : this.$emailConnectorMailBoxService.scheduledErrorMessage(error, this,
          'emailConnector.mailBox.newEmail.drawer.scheduled.updateError'), changed ? 'info' : 'error');
      if (this.isLeft(asked.session)) {
        sayReason();
        if (asked.snapshot) {
          await this.keepAsNewDraft(asked.session, {...asked.snapshot, alreadySent: surelySent, refusal});
        }
      } else if (this.onScheduleIdentityRefused(error)) {
        return;
      } else if (lost && !asked.snapshot) {
        // Nothing of the user's to keep, and the text on screen is no longer the mail's.
        sayReason();
        this.finishScheduledEdit(asked);
        return;
      } else if (lost) {
        const kept = await this.keepEditsAsNewDraft(surelySent, refusal);
        if (!kept) {
          if (!refusal) {
            sayReason();
          }
          this.sayOfText('emailConnector.mailBox.newEmail.drawer.draft.changed.notKept', 'error', [], refusal);
        } else if (changed || kept.notKept.length || (alreadySent && !surelySent)) {
          this.sayTextKept(kept.notKept, kept.sentWithout, refusal);
        } else {
          this.$root.$emit('alert-message', this.$t(surelySent
            ? 'emailConnector.mailBox.newEmail.drawer.scheduled.alreadySent'
            : 'emailConnector.mailBox.newEmail.drawer.scheduled.gone'), 'warning');
        }
      } else {
        sayReason();
        if (asked.written && !(await this.editScheduledEmail(asked.written, asked))) {
          // Its edits are the mail's by now, and its uploads are released: nothing to edit here.
          this.finishScheduledEdit(asked);
        }
        return;
      }
      this.$root.$emit('scheduled-emails-changed');
      this.$root.$emit('refresh-email-box');
    },
    /**
     * Keeps what is on screen as a new draft, when the scheduled mail it was an edit of
     * can no longer take it: the text and recipients, and the files added on screen. The
     * scheduled mail's own files are its, and stay with it. The composer is then on that
     * draft; a save asked meanwhile waits for it.
     *
     * @param {boolean} alreadySent - whether that mail went out without these edits
     * @param {string} refusal - why it could not take them, when it is being sent or may have been
     * @returns {Promise<object>} {draft, notKept, sentWithout} once the new draft is stored
     *          (storeAsNewDraft), null when given up
     */
    async keepEditsAsNewDraft(alreadySent, refusal) {
      const snapshot = {...this.snapshotDraft(), alreadySent, refusal};
      // Still going up: it stays a chip, and joins the draft by itself once there.
      snapshot.files = snapshot.files.filter(file => !file.uploading);
      this.scheduleMode = false;
      this.scheduledEdit = null;
      this.resetDraftTracking();
      this.attachments = this.attachments.filter(attachment => !attachment.stored);
      this.title = this.$t('emailConnector.mailBox.newEmail.drawer.draft.title');
      const session = this.draftSession;
      session.unsaved = true;
      session.keepAs = {alreadySent, refusal, draftLocalId: snapshot.draftLocalId, newLocalId: snapshot.newLocalId, asked: this.keptText(snapshot)};
      session.pending++;
      this.loading = true;
      try {
        const kept = await this.enqueue(session, () => this.storeAsNewDraft(snapshot)
          .then(async stored => {
            await this.showKeptDraft(session, snapshot, stored);
            return stored;
          }));
        return kept;
      } catch (e) {
        if (session === this.draftSession) {
          // The next change, or the close, asks again with the files (keepAs).
          this.savedSignature = '';
        }
        return null;
      } finally {
        session.pending--;
        if (session === this.draftSession) {
          this.loading = false;
        }
      }
    },
    /**
     * Puts a composer on the draft its text was kept in: the files as that draft has them,
     * and the pictures pointing at their copies. Words typed meanwhile are left as they are,
     * and saved next; a file taken off meanwhile is taken off the draft.
     *
     * @param {object} session - the draft session of that text
     * @param {object} snapshot - the composed state that was kept
     * @param {object} kept - {draft, notKept, copies} (storeAsNewDraft)
     * @returns {Promise<void>} resolved once done
     */
    async showKeptDraft(session, snapshot, {draft, notKept, copies}) {
      // Compared before the pictures move, as both were read.
      const typed = this.isLeft(session) || this.composeSignature() !== snapshot.signature;
      session.localId = draft.draftLocalId;
      session.kept = {draftLocalId: draft.draftLocalId, copies, ownMailbox: !!snapshot.mailboxDelegationId && !draft.sendDelegationId};
      const kept = this.sinceKept(session, snapshot);
      // As it was created, whatever the answer says: written by somebody else since, its next
      // save is refused and their text shown (onDroppedSave).
      session.revision = 1;
      session.known = draftFingerprint(this.draftPayload(kept, null, 1));
      session.state = draft.draftState;
      session.unsaved = false;
      session.keepAs = null;
      session.keptWithout = notKept;
      session.taken = snapshot.files.map(file => file.uploadId).filter(uploadId => copies[uploadId]);
      const files = this.isLeft(session) ? session.filesLeft : this.attachments;
      const shown = new Set((files || []).map(attachment => attachment.uploadId));
      const removed = files ? session.taken.filter(uploadId => !shown.has(uploadId)).map(uploadId => copies[uploadId]) : [];
      if (!this.isLeft(session)) {
        if (session.kept.ownMailbox) {
          this.seedDraftMailbox(draft);
        }
        this.showKeptText(session, kept, {draft, removed, typed});
      }
      // One after the other: each moves the draft's revision.
      await removed.reduce((before, id) => before.then(() => this.takeOffKeptDraft(session, draft, id)), Promise.resolve());
    },
    /**
     * Takes off the kept draft a file its user removed while it was being kept. Refused, the
     * file is on the draft still, and shown again.
     *
     * @param {object} session - the draft session
     * @param {object} draft - the draft as it was kept
     * @param {number} id - the id of the file on that draft
     * @returns {Promise<void>} resolved once done
     */
    async takeOffKeptDraft(session, draft, id) {
      try {
        this.applyDraftRevision(session, await this.$emailConnectorMailBoxService.removeDraftAttachment(session.localId, id));
      } catch (e) {
        this.$root.$emit('alert-message', this.$t('emailConnector.mailBox.newEmail.drawer.attach.error'), 'error');
        if (!this.isLeft(session)) {
          this.attachments = [...this.attachments, ...this.storedAttachmentChips(draft).filter(chip => chip.id === id)];
        }
      }
    },
    /**
     * The part of showKeptDraft the user sees: the pictures, the files and what counts as
     * saved.
     *
     * @param {object} session - the draft session on screen
     * @param {object} kept - the composed state that was kept, as it is by now (sinceKept)
     * @param {object} shown - {draft, removed, typed}: the draft, the ids of its files taken
     *          off the screen meanwhile, and whether the text was changed meanwhile
     * @returns {void}
     */
    showKeptText(session, kept, {draft, removed, typed}) {
      const sent = new Set(kept.files.map(file => file.keptUploadId || file.uploadId));
      if (this.inlinedAttachmentIds(this.email.content.body).size) {
        this.email.content.body = this.withPicturesMoved(session, this.email.content.body);
      }
      if (session.askedSignature) {
        // The same words as at the click on Send, their pictures moved (isTypedSinceAsked).
        session.askedSignature = this.sinceKept(session, {files: [], signature: session.askedSignature}).signature;
      }
      this.attachments = [
        // By the text on screen: a copied picture it does not show is a file the user sees.
        ...this.storedAttachmentChips({content: {body: this.email.content.body, attachments: draft.content?.attachments}})
          .filter(chip => !removed.includes(chip.id)),
        ...this.attachments.filter(attachment => attachment.uploading || !sent.has(attachment.uploadId)),
      ];
      // Words typed since are the user's, and stored nowhere: not what was read.
      session.readSignature = typed ? kept.signature : this.composeSignature();
      this.savedSignature = typed ? '' : session.readSignature;
      if (typed) {
        this.onComposeChanged();
      }
    },
    /**
     * The text on screen, its pictures where they are by now: the editor still writes the
     * addresses it was given first.
     *
     * @returns {string} the body
     */
    shownBody() {
      return this.withPicturesMoved(this.draftSession, this.email.content.body);
    },
    /**
     * A body written before its text was kept as the draft of this session, its pictures
     * pointing at their copies. Left alone on any other draft.
     *
     * @param {object} session - the draft session
     * @param {string} body - the body
     * @returns {string} the body to show, store or send
     */
    withPicturesMoved(session, body) {
      return session.kept && session.kept.draftLocalId === session.localId ? withKeptPictures(body, session.kept) : body;
    },
    /**
     * A composed state read before its text was kept as the draft of this session, as it is
     * by now: on that draft, with its files and its mailbox. One read since is not changed.
     *
     * @param {object} session - the draft session
     * @param {object} snapshot - the composed state
     * @returns {object} the state to store
     */
    sinceKept(session, snapshot) {
      const kept = session.kept;
      if (!kept || kept.draftLocalId !== session.localId) {
        return snapshot;
      }
      const signature = JSON.parse(snapshot.signature);
      signature[1] = this.withPicturesMoved(session, signature[1]);
      const text = {
        ...snapshot,
        draftLocalId: kept.draftLocalId,
        body: this.withPicturesMoved(session, snapshot.body),
        files: snapshot.files.map(file => {
          const id = file.uploadId && kept.copies[file.uploadId];
          return id ? {...file, id, uploadId: null, keptUploadId: file.uploadId} : file;
        }),
      };
      if (kept.ownMailbox) {
        text.mailboxDelegationId = null;
        text.sendMode = null;
        signature[6] = null;
      }
      text.signature = JSON.stringify(signature);
      return text;
    },
    /**
     * What a request to keep a text asks for, to tell a request made again from another one.
     *
     * @param {object} snapshot - the composed state
     * @returns {string} its text and its files, as one string
     */
    keptText(snapshot) {
      return JSON.stringify([snapshot.signature, snapshot.files.filter(file => !file.uploading).map(file => [file.id, file.uploadId])]);
    },
    /**
     * Throws the edits away, and the composer with them: the scheduled mail stays as it
     * was, with no request made.
     *
     * @returns {void}
     */
    discardScheduledChanges() {
      this.emptyComposer();
      this.close();
    },
    /**
     * The "On <date>, <sender> wrote:" line above a reply's quoted block.
     *
     * Every part of it is somebody else's: the date the message arrived and the name
     * and address it came from. So every part of it is escaped on the way into
     * markup, and the only thing this composer contributes is the sentence around
     * them — which is UI text, so it comes from the bundle and not from here.
     *
     * The date is formatted by the same helper the forward header and the message
     * header use, in full, so a quote reads in the reader's language and clock
     * rather than in a format invented for this one line. The word between the day
     * and the time is the forward header's: it is the same word, already translated
     * into every locale this addon ships, and a second key for it would only ask
     * translators to say "at" twice and read as the untranslated key until they had.
     *
     * @param {object} email - the message being replied to
     * @returns {string} the attribution line, ready to sit in markup
     */
    replyAttribution(email) {
      const at = this.$t('emailConnector.mailBox.forwardEmail.drawer.date.at');
      const date = this.$emailConnectorMailBoxService.formatDateString(email.receivedDate, '', at, true);
      const name = personName(email.sender);
      const address = email.sender?.address?.trim();
      // Name and address together, the way a mail header reads, and whichever one
      // exists when only one does — never a dangling pair of empty angle brackets.
      const sender = name && address ? `${escapeHtml(name)} &lt;${escapeHtml(address)}&gt;`
        : escapeHtml(name || address || '');
      return this.$t('emailConnector.mailBox.replyEmail.drawer.quote.attribution', {
        0: escapeHtml(date),
        1: sender,
      });
    },
    /**
     * Narrows recipient chips to what the send API consumes.
     *
     * @param {Array} recipients - the field's chips
     * @returns {Array} [{address}] entries
     */
    toAddresses(recipients) {
      return (recipients || []).map(recipient => ({ address: recipient.address?.trim() }))
        .filter(recipient => recipient.address);
    },
    /**
     * The same chips for a draft save, keeping the name each one carries so that
     * resuming the draft puts back the chips the user typed rather than bare
     * addresses. Avatars stay out: they are resolved from the address on the way
     * back in, and storing a URL would only let it go stale.
     *
     * A name is stored only when it is one somebody chose. The chip of a bare typed
     * address reads as that address, and writing that back as a display name would
     * store an invention — after which the row can no longer say whether the person
     * has a name, and a later lookup that finds their real one has to fight it.
     *
     * @param {Array} recipients - the field's chips
     * @returns {Array} [{name, address}] entries
     */
    toDraftRecipients(recipients) {
      return (recipients || []).map(recipient => {
        const address = recipient.address?.trim();
        const name = personName(recipient);
        return {
          name: name === address ? null : name,
          address: address,
        };
      }).filter(recipient => recipient.address);
    },
    /**
     * Makes the composed body travel as the sender saw it: its empty lines kept
     * (keepEmptyLines), and the quoted blocks the editor produced widened into
     * something a mail client renders as a quote.
     *
     * @param {string} html - the composed body
     * @returns {string} the body to send
     */
    formatEmailBody(html) {
      if (!html) {
        return html;
      }
      return keepEmptyLines(html).replace(/<blockquote>/g, `
      <blockquote style="
        margin: 0 0 0 6px;
        padding-left: 8px;
        border-left: 1px solid #ccc;
      ">
     `);
    }
  }
};
</script>