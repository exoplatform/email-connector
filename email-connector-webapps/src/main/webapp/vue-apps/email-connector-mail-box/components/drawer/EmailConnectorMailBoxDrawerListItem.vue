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
  <!-- In full screen the row is dragged onto a folder of the column (EXO-90421), and
       fades while its messages are the ones dragged. No draggable attribute otherwise:
       the narrow layout keeps the browser's default for what the row holds. -->
  <!-- eslint-disable-next-line vuejs-accessibility/no-static-element-interactions -->
  <div
    :style="rowStyle"
    v-bind="canDrag ? { draggable: 'true' } : {}"
    @dragstart="onDragStart"
    @dragend="onDragEnd"
    @mouseenter="!isMobile && (isHover = true)"
    @mouseleave="pointerDown = false; !isMobile && (isHover = false)"
    @mousedown="pointerDown = true"
    @mouseup="pointerDown = false"
    @focusin="onFocusIn"
    @focusout="onFocusOut"
    :class="backgroundClass"
    class="position-relative no-border pt-3 pb-3 ps-4 pe-4">
    <div
      v-if="absolute"
      :class="[
        'position-absolute',
        'my-auto',
        't-0',
        'b-0',
        'd-flex',
        'align-center',
        'justify-center',
        movingLeft ? 'blue darken-1 r-0' : 'red darken-1 l-0'
      ]"
      :style="{
        width: `${gapSize}px`,
        overflow: 'hidden'
      }">
      <v-card
        class="transparent d-flex flex-column align-center justify-center"
        :width="gapSize"
        min-width="85"
        dark
        flat>
        <v-icon size="24">{{ movingLeft && 'fa-archive' || 'fa-trash' }}</v-icon>
        <span class="text-no-wrap mt-3">{{ movingLeft && $t('emailConnector.mailBox.list.drawer.detail.archive.label') || $t('emailConnector.mailBox.list.drawer.detail.delete.label') }}</span>
      </v-card>
    </div>
    <!-- The horizontal pan is the swipe's (v-touch listens passively, so it cannot
         cancel the browser's): touch-action leaves the browser the vertical scroll and
         the zoom only. -->
    <div
      class="d-flex"
      style="touch-action: pan-y pinch-zoom;"
      v-touch="{
        start: moveStart,
        end: moveEnd,
        move: moveSwipe,
      }"
      :class="absolute && 'position-relative' || 'position-static'"
      :style="absolute && {
        transform: `translateX(${left}px)`,
        width: `${minWidth}px`,
        'min-width': `${minWidth}px`,
      }">
      <!-- The sender's avatar, which is also the row's checkbox (EXO-90891): the
           checkbox takes its place while the row is hovered (in the narrow drawer, the
           avatar itself) or holds the keyboard focus, and on every row in select mode
           (showCheckbox). On a phone, with no hover, a tap
           on the avatar ticks the row and enters select mode. The box keeps its size
           whichever shows, so the row never shifts under the pointer. The checkbox is
           disabled as well as unclickable for a row the server has not listed yet
           (refreshPending): pointer-events stops the mouse, not Tab + Space, and a
           placeholder UID must not enter the selection. -->
      <!-- eslint-disable-next-line vuejs-accessibility/click-events-have-key-events, vuejs-accessibility/no-static-element-interactions -->
      <div
        class="row-avatar d-flex align-center justify-center align-self-start flex-shrink-0 me-4"
        style="width: 32px; height: 32px;"
        @mouseenter="avatarHover = !isMobile"
        @mouseleave="avatarHover = false"
        @focusin="avatarHover = !isMobile"
        @focusout="avatarHover = false"
        @keydown="onAvatarKeydown"
        @click="onAvatarClick">
        <v-checkbox
          v-if="showCheckbox"
          class="ma-0 pa-0"
          color="var(--allPagesGreyColorLighten1, #707070)"
          background-color="transparent"
          hide-details
          :aria-label="selectLabel"
          :input-value="selected"
          :disabled="email.refreshPending"
          @click.stop
          @change="onSelectChange" />
        <email-connector-mail-box-drawer-list-item-detail-sender-avatar
          v-else
          :email="email"
          :person="avatarPerson"
          :size="32"
          class="ma-0" />
      </div>
      <div class="flex-grow-1 no-min-width">
        <!-- eslint-disable vuejs-accessibility/no-static-element-interactions -->
        <!-- data-thread-key is how the arrow keys find the row they stand on, and
             aria-current tells a screen reader which conversation the reader shows --
             the one it shows, not the one the keyboard highlight is passing over. No
             outline: the arrow keys focus the row, and the row's own grey background
             (lit on focus, see isHover) is the cue; the browser's ring drawn over it
             read as a stray blue box. Inline because this webapp bundles no CSS. -->
        <div
          class="clickable"
          style="outline: none;"
          tabindex="0"
          :data-thread-key="threadKey"
          :aria-current="inReader ? 'true' : null"
          :aria-label="ariaLabel"
          @click="openDetail"
          @keydown.enter="openDetail"
          @keydown.space.prevent="openDetail"
          v-touch-hold="openActionMenuDrawer">
          <v-list-item
            ref="mail"
            :class="['height-auto', 'px-0', 'pb-2', { 'ms-n3': threadUnread }]">
            <v-list-item-avatar
              v-if="threadUnread"
              width="8"
              min-width="8"
              height="8"
              :color="UNREAD_DOT_COLOR"
              class="my-0 me-1" />
            <v-list-item-content :class="['py-0', { 'font-weight-bold': threadUnread }]">
              <!-- The participants line, and after them the conversation's size.
                   A conversation the user has a reply half-written in says so right
                   here, last among the participants and in the platform's error
                   colour — the point being that you can see a reply is unfinished
                   without opening anything, which is what stops it being forgotten.
                   A plain span with no listener of its own: this list streams
                   thousands of rows, and one handler per row is a real cost. -->
              <!-- In a list gathering several folders' mails, the folder the mail sits in
                   follows the sender (EXO-90882): the name gives way first, the chip
                   never wraps, and the subject line is left to the subject. -->
              <v-list-item-title class="d-flex align-center">
                <span class="text-truncate">{{ participants }}</span><span
                  v-if="showDraftMarker"
                  class="error--text font-weight-regular flex-shrink-0">{{ draftMarker }}</span><span
                    v-if="threadCount > 1"
                    class="text-light-color ms-1 font-weight-regular flex-shrink-0">{{ threadCount }}</span>
                <v-chip
                  v-if="folderName"
                  :title="folderName"
                  style="max-width: 50%;"
                  class="row-folder ms-2 flex-shrink-0 font-weight-regular"
                  x-small
                  outlined>
                  <span class="text-truncate">{{ folderName }}</span>
                </v-chip>
              </v-list-item-title>
            </v-list-item-content>
            <v-list-item-action class="my-0 flex-row align-center">
              <!-- Quiet favorite, next to the date (the unread dot keeps the left edge):
                   always there when set, offered on hover to set it.
                   It keeps its box at all times and only fades, exactly like the row
                   actions beside it. Anything that takes the icon out of the layout --
                   v-if, or v-show, which sets display:none -- resizes the row as the pointer
                   arrives: the date shifts, the pointer ends up over different content,
                   the hover drops, and the row flickers as long as the cursor rests.
                   A 36px button like the row's actions, or a bare icon where the flag is
                   read only; its negative margins take 10px off what it adds to the
                   line's height (26px for the button), so the row is no taller. -->
              <email-connector-mail-box-drawer-favorite-toggle
                v-if="!selectMode"
                :style="{
                  opacity: threadFavorite || isHover ? 1 : 0,
                  pointerEvents: threadFavorite || isHover ? 'auto' : 'none',
                  marginTop: '-5px',
                  marginBottom: '-5px'
                }"
                :favorite="threadFavorite"
                :can-toggle="canToggleFavorite && !selectMode"
                :shared-owner="starSharedOwner"
                :size="20"
                :fixed-button-size="36"
                @toggle="toggleThreadFavorite" />
              <!-- The row's actions stand in the date's place while the pointer or the
                   keyboard rests on the row, or its menu is open (EXO-91677): Archive and
                   Delete, then the menu. Archive and Delete are what the swipe does on
                   mobile, so not on a draft or a row the swipe offers nothing on
                   (readOnly); none of them on mobile, which has the swipe and the long
                   press, nor in select mode, where the selection bar acts. Laid over the
                   date, which only fades; the slot keeps the buttons' width on every row,
                   so nothing moves on hover. -->
              <div
                :style="rowActions && { minWidth: rowActionsWidth }"
                class="position-relative d-flex justify-end">
                <v-list-item-subtitle
                  :style="rowActionsShown && { opacity: 0 }"
                  v-text="receivedDate" />
                <div
                  v-if="rowActions"
                  :style="{
                    opacity: rowActionsShown ? 1 : 0,
                    pointerEvents: rowActionsShown ? 'auto' : 'none'
                  }"
                  class="position-absolute t-0 b-0 r-0 d-flex align-center">
                  <email-connector-mail-box-drawer-list-item-quick-actions
                    v-if="showQuickActions"
                    :can-archive="$emailConnectorMailBoxService.canArchive(email.folder)"
                    :can-delete="$emailConnectorMailBoxService.canDelete(email.folder)"
                    @archive="emitForRow('archive-email')"
                    @delete="emitForRow('delete-email')" />
                  <email-connector-mail-box-drawer-list-item-action-menu
                    :email="email"
                    :thread="thread"
                    @open="menuOpen = true"
                    @close="menuOpen = false" />
                </div>
              </div>
            </v-list-item-action>
          </v-list-item>
          <v-list-item
            class="px-0 height-auto">
            <v-list-item-content class="py-0">
              <v-list-item-subtitle :class="['mb-1 text-color d-flex align-center', { 'font-weight-bold': threadUnread }]">
                <!-- The suggestions of an assistant waiting for the user on this mail, or on
                     the mails of its conversation (EXO-90669), before the subject: the left
                     edge is never under the row's hover actions. The Suggestions view's own
                     icon and a flat number in the secondary colour (EXO-90890), so it is never
                     taken for a count of messages. A native title, not a v-tooltip: this list
                     streams thousands of rows. -->
                <span
                  v-if="waitingSuggestionCount"
                  :title="waitingSuggestionsLabel"
                  :aria-label="waitingSuggestionsLabel"
                  role="img"
                  class="row-waiting-suggestions d-inline-flex align-center text-light-color text-no-wrap me-2 flex-shrink-0 caption font-weight-regular"><v-icon
                    size="12"
                    class="text-light-color me-1">{{ suggestionsIcon }}</v-icon>{{ waitingSuggestionCount }}</span>
                <span class="text-truncate">{{ subject }}</span>
              </v-list-item-subtitle>
              <v-list-item-subtitle
                v-if="excerpt"
                v-text="excerpt" />
              <!-- The shared mailbox a draft was written in (EXO-90595), as the Scheduled
                   view names it; nothing for the user's own. -->
              <v-list-item-subtitle
                v-if="draftMailboxLabel"
                :class="email.sendMailbox.shared ? 'text-light-color' : 'warning--text'"
                class="caption text-truncate draft-mailbox">
                <v-icon
                  :class="email.sendMailbox.shared ? 'icon-default-color' : 'warning--text'"
                  size="11"
                  class="me-1">
                  fas fa-user-friends
                </v-icon>
                {{ draftMailboxLabel }}
              </v-list-item-subtitle>
            </v-list-item-content>
            <!-- What a list of search hits says of a hit outside the local copy
                 (EXO-90871): a cloud, fetched when opened. A native title, as the count
                 above: this list streams thousands of rows. -->
            <v-list-item-action
              v-if="notCached"
              class="my-0 ms-2 flex-row align-center flex-shrink-0">
              <v-icon
                :title="$t('emailConnector.mailBox.search.notCached')"
                size="14"
                class="text-light-color row-not-cached">
                fa-cloud-download-alt
              </v-icon>
            </v-list-item-action>
          </v-list-item>
        </div>
        <email-connector-mail-box-drawer-list-item-attachments
          :email-attachments="emailAttachments"
          v-if="hasAttachments" />
      </div>
    </div>
  </div>
</template>

<script>
import { selectionKey } from '../../js/EmailConnectorMailBoxSelection.js';
import { waitingSuggestionCount } from '../../js/EmailConnectorMailFilters.js';
import { SUGGESTIONS_VIEW, UNREAD_DOT_COLOR, folderIcon } from '../../js/EmailConnectorMailBoxService.js';
import { canDragFrom, dragLabel, dragPayloadOfRow, draggedRowCount, startDrag } from '../../js/EmailConnectorMailBoxDragAndDrop.js';

// The icon the folder column gives the Suggestions view, read once for every row: the
// waiting suggestions of a row show under it (EXO-90890).
const SUGGESTIONS_ICON = folderIcon({ key: SUGGESTIONS_VIEW, type: 'BUILT_IN' });

export default {
  data() {
    return {
      UNREAD_DOT_COLOR,
      menuOpen: false,
      isHover: false,
      // Whether the keyboard focus is inside the row: kept apart from the pointer's
      // hover, so the pointer leaving never takes the focused checkbox away (EXO-90891).
      isFocused: false,
      // Whether a press of the pointer is what brings the focus in, not the keyboard.
      pointerDown: false,
      // Whether the pointer is over the avatar itself: what turns it into the checkbox in
      // the narrow drawer, where the row's hover alone left a row looking avatar-less.
      avatarHover: false,
      absolute: false,
      left: 0,
      startEvent: null,
      minWidth: 0,
      movingLeft: false,
      isSwiping: false,
    };
  },
  props: {
    email: {
      type: Object,
      default: () => null,
    },
    thread: {
      type: Object,
      default: () => null,
    },
    selectMode: {
      type: Boolean,
      default: false,
    },
    selectedEmails: {
      type: Array,
      default: () => [],
    },
    emails: {
      type: Array,
      default: () => [],
    },
    syncInProgress: {
      type: Boolean,
      default: false,
    },
    expanded: {
      type: Boolean,
      default: false,
    },
    // The UID the list last opened (set-opened), as the server numbers it.
    openedEmailId: {
      type: [Number, String],
      default: null,
    },
    // The message the full-screen reader shows beside the list; none in the narrow
    // layout, where there is no reader beside it.
    readerEmailId: {
      type: [Number, String],
      default: null,
    },
    webmailUrl: {
      type: String,
      default: null,
    },
    // The mail being dragged from the list, {folder, ids}, null when none is (EXO-90421).
    dragSource: {
      type: Object,
      default: null,
    },
    // The key the list walks and lights the row by (data-thread-key), when it is not
    // the conversation's own (EXO-90871): a list of hits -- a search's, the Suggestions
    // view's -- keys each by folder and UID, a UID numbering a message within its folder
    // only. Null for a row of a folder's list, keyed by its conversation.
    rowKey: {
      type: String,
      default: null,
    },
    // The key of the row the reader shows, as rowKey keys it: a row keyed by rowKey is
    // lit by that key, never by its UID alone, which another folder's hit may share.
    openedKey: {
      type: String,
      default: null,
    },
    // Whether to name the folder the row sits in: a list gathering several folders' mails.
    showFolder: {
      type: Boolean,
      default: false,
    },
    // The mailbox's folders as the drawer lists them, to name the row's by (showFolder):
    // a prop, so the name follows the list as it loads.
    folders: {
      type: Array,
      default: () => [],
    },
  },
  computed: {
    /**
     * Whether the row may be dragged onto a folder: in full screen only, never on a
     * phone (its touch gestures stay the swipe and the long press), and only a row the
     * move, delete and spam actions are offered on (canDragFrom).
     *
     * @returns {Boolean} true when the row is draggable
     */
    canDrag() {
      return this.expanded && !this.isMobile && canDragFrom(this.email.folder, this.email);
    },
    /**
     * Whether the row's messages are among the ones being dragged, to fade it.
     *
     * @returns {Boolean} true while they are
     */
    dragged() {
      const drag = this.dragSource;
      return !!drag && drag.folder === (this.email.folder || 'INBOX')
        && this.$emailConnectorMailBoxService.threadIdsInFolder(this.email, this.thread).some(id => drag.ids.includes(id));
    },
    /**
     * How many suggestions of an assistant wait for the user on the row's mail, or on the
     * mails of its conversation that the list holds, as the list last read them.
     *
     * @returns {number} the count, 0 when none
     */
    waitingSuggestionCount() {
      return waitingSuggestionCount(this.thread?.emails || [this.email]);
    },
    /**
     * What the count before the subject says, for the tooltip and screen readers.
     *
     * @returns {string} the label
     */
    waitingSuggestionsLabel() {
      return this.waitingSuggestionCount === 1
        ? this.$t('emailConnector.mailBox.list.drawer.waitingSuggestionsOne')
        : this.$t('emailConnector.mailBox.list.drawer.waitingSuggestionsCount', { 0: this.waitingSuggestionCount });
    },
    /**
     * The icon the waiting suggestions show under: the Suggestions view's own, as the
     * folder column draws it.
     *
     * @returns {string} the icon class
     */
    suggestionsIcon() {
      return SUGGESTIONS_ICON;
    },
    gapSize() {
      return Math.abs(this.left);
    },
    receivedDate() {
      return this.$emailConnectorMailBoxService.formatDateString(this.email.receivedDate, this.$t('emailConnector.mailBox.list.drawer.yesterday'));
    },
    isMobile() {
      return this.$vuetify.breakpoint.smAndDown;
    },
    hasAttachments() {
      return this.emailAttachments.length > 0;
    },
    // A thread row shows the attachments of the whole conversation, so a file on any
    // message (not only the latest) still surfaces a chip on the collapsed thread.
    emailAttachments() {
      if (this.thread) {
        return this.thread.emails.flatMap(message => message.content?.attachments || []);
      }
      return this.email.content?.attachments || [];
    },
    /**
     * The line under the subject: the opening words of the message's body, or that the
     * body is empty. A hit of a search or a mail of the Suggestions view in the local
     * copy carries them as a listed row does (EXO-90882); a hit outside the copy has no
     * body to quote, which is not the same as an empty body: the line is left out.
     *
     * @returns {String} the line, or an empty string for none
     */
    excerpt() {
      if (this.email.content) {
        return this.email.content.excerpt || this.$t('emailConnector.mailBox.list.drawer.emptyEmail');
      }
      return '';
    },
    /**
     * Whether the row is a search hit outside the local copy, pulled in when opened: a
     * hit says so itself; a listed row, always in the copy, says nothing.
     *
     * @returns {Boolean} true for a hit not yet in the copy
     */
    notCached() {
      return this.email.cached === false;
    },
    /**
     * The folder the row sits in, named as the folder column names it, when the list
     * asked for it (showFolder): read off the folders the drawer lists (folders), the
     * key itself while the folder is unknown to it -- a list of hits may draw its rows
     * before the mailbox's folders have landed, and the name then follows them.
     *
     * @returns {String} the folder's name, or an empty string when not asked for
     */
    folderName() {
      if (!this.showFolder) {
        return '';
      }
      const key = this.email.folder || 'INBOX';
      const folder = this.folders.find(candidate => candidate.key === key);
      return folder ? this.$emailConnectorMailBoxService.folderLabel(folder, this.$t.bind(this)) : key;
    },
    subject() {
      return this.email.subject || this.$t('emailConnector.mailBox.list.drawer.noSubject');
    },
    threadIds() {
      return this.thread ? this.thread.mailRemoteIds : [this.email.mailRemoteId];
    },
    /**
     * The row's key, as groupEmailsByThread builds it: what the arrow keys use to find
     * the row they stand on and the one they go to.
     *
     * @returns {String} the key
     */
    threadKey() {
      return this.rowKey || String(this.thread ? this.thread.threadId : this.email.mailRemoteId);
    },
    /**
     * How many messages the row's conversation holds: the grouped thread's count in a
     * folder's list, the count a hit or a Suggestions mail carries (EXO-90882) -- the
     * folder list's own --, a lone mail otherwise.
     *
     * @returns {Number} the count, 1 at least
     */
    threadCount() {
      return this.thread ? this.thread.count : this.email.threadCount || 1;
    },
    // Whether this row IS a draft, as opposed to a message whose conversation holds
    // one. The two are different rows on different screens and are labelled by
    // different rules; the local id is the same thing the reader, the swipe and the
    // context menu already key on, rather than which folder happens to be listed.
    isDraft() {
      return !!this.email.draftLocalId;
    },
    /**
     * The line naming the shared mailbox this draft was written in (EXO-90595), when the
     * Drafts listing named one.
     *
     * @returns {String} the line, or an empty string
     */
    draftMailboxLabel() {
      return this.isDraft ? this.$emailConnectorMailBoxService.draftMailboxLabel(this.email.sendMailbox, this, this.email.sendMode) : '';
    },
    // Who the row names, which is not the same question for a draft as for a message.
    //
    // A message names its sender, as it always has. A DRAFT's sender is the account
    // owner — always, that is what a draft is — so naming it named the user to
    // themselves on every draft they had, and never named the person the
    // conversation was actually with: a reply to Véronika read "benjamin benjamin,
    // Draft 2". A draft is named after its CONVERSATION instead, by the other people
    // in it, which is what Gmail shows and what the product owner asked for.
    //
    // Out of the same per-conversation summary the count and the marker come from,
    // deliberately: three facts about one conversation rendered side by side, from
    // one server answer, so a name cannot appear beside a marker that disagrees with
    // it. NOT out of the draft's own recipients, which are what the user has typed so
    // far and say nothing about who wrote the mail being answered.
    //
    // A draft that answers nothing has no other participants and is named by nothing
    // at all — the row is then the marker alone, again Gmail's shape. The owner's own
    // name never appears: Gmail's word for that is "me", and only ever alongside
    // somebody else, which is a change to how every row of this list is labelled
    // rather than to how a draft's is. The server leaves the owner out; nothing here
    // has to know their address.
    participants() {
      return this.isDraft ? this.threadParticipants.join(', ') : this.senderName;
    },
    /**
     * Who sent the message: by name, by address for a sender with none, nothing for a
     * row that names none -- a hit is read with what the search or the server gave of
     * it (EXO-90871).
     *
     * @returns {String} the sender's name
     */
    senderName() {
      return this.email.sender?.name || this.email.sender?.address || '';
    },
    /**
     * Who the row's avatar draws, by the rule its first line names people by
     * (participants): a message's sender -- in Sent, the user themselves, as the line
     * reads --, a draft's first other participant, known by name only, so drawn with
     * initials. Null for the message's sender.
     *
     * @returns {Object} {name}, or null for the sender
     */
    avatarPerson() {
      return this.isDraft && this.threadParticipants.length ? { name: this.threadParticipants[0] } : null;
    },
    /**
     * Whether the avatar shows as the row's checkbox: in select mode, while the row
     * holds the keyboard focus, and under the pointer -- anywhere on the row in full
     * screen, on the avatar itself in the narrow drawer, where a row hovered for
     * reading would otherwise lose its avatar. Neither pointer nor focus counts on a
     * phone.
     *
     * @returns {Boolean} true when the checkbox shows
     */
    showCheckbox() {
      return this.selectMode || this.isFocused || (this.expanded ? this.isHover : this.avatarHover);
    },
    /**
     * What the row's checkbox is called, for screen readers.
     *
     * @returns {String} the label
     */
    selectLabel() {
      return this.$t('emailConnector.mailBox.list.drawer.selectRow', { 0: this.participants || this.draftMarker, 1: this.subject });
    },
    // Server-stamped, read off the thread the grouping built or off the lone row,
    // exactly like the draft flag beside it.
    threadParticipants() {
      return (this.thread ? this.thread.participants : this.email.threadParticipants) || [];
    },
    // Whether this draft answers a conversation there is something to show of.
    //
    // Deliberately NOT "does it have a threadId": every draft has one, because a
    // draft that references nothing threads as a conversation of one, so the id is
    // present either way and says nothing. What tells the two apart is whether the
    // conversation holds anything BESIDES the draft, and that is exactly what the
    // count beside the participants already is — the server's per-conversation
    // aggregate, DISTINCT by Message-ID across every folder, so a plain draft counts
    // 1 and a reply counts the mail it answers too. Read off the same number the row
    // renders, so what the user sees and what the click does cannot disagree.
    //
    // It is also right in the awkward case rather than merely safe: when the parent
    // has fallen out of the cache window the count drops back to 1 and this says
    // "no conversation" — which is the truth, since opening the reader would show an
    // empty one.
    draftHasConversation() {
      return this.isDraft && this.threadCount > 1;
    },
    // Whether this conversation carries a reply the user never sent. Server-stamped
    // (the draft is a DRAFTS row and this list holds one folder's rows), so it is
    // read off the thread the grouping built, or off the lone row when there is no
    // thread.
    threadHasDraft() {
      return this.thread ? !!this.thread.hasDraft : !!this.email.threadHasDraft;
    },
    // Shown wherever the conversation carries one, the Drafts folder's own listing
    // included. This reverses what slice 6 chose — it suppressed the marker on a row
    // that IS a draft, on the reasoning that saying so on every row of Drafts is
    // noise — and it is a product decision, not something the code discovered: in a
    // list of CONVERSATIONS the marker says "this thread has an unfinished reply",
    // which is information about the thread rather than about the row, and that is
    // worth reading inside Drafts as much as outside it. There is nothing left to
    // decide per row, so the whole rule is now the flag.
    showDraftMarker() {
      return this.threadHasDraft;
    },
    // ", Draft" — built here rather than in the template so the separator sits
    // against the name with no margin of its own, the way a list separator reads.
    // The label is a key of its own and not the thread strip's: the two are separate
    // surfaces (the strip names a thing on screen, this qualifies a participant
    // list), and sharing one key would let a change to either silently rewrite the
    // other.
    //
    // The separator goes with a name and not without one. A draft that answers
    // nothing has nobody to be listed after, and Gmail renders it as the bare word:
    // a leading comma there would be punctuation attaching a marker to an absence.
    draftMarker() {
      const label = this.$t('emailConnector.mailBox.list.drawer.draft.label');
      return this.participants ? `, ${label}` : label;
    },
    // A thread is unread when any of its messages is unread; a lone email falls back to its own flag.
    threadUnread() {
      return this.thread ? this.thread.unreadCount > 0 : !this.email.read;
    },
    // A thread shows the favorite when any of its messages in the row's own folder carries
    // the flag: the ones the star's click changes (a search row may gather other folders').
    threadFavorite() {
      return this.$emailConnectorMailBoxService.threadRowsInFolder(this.email, this.thread).some(message => message.starred);
    },
    // The favorite is pushed to the row's own folder, so every folder can toggle it but
    // the read-only ones (Trash, Spam) and Drafts, and in a shared mailbox only where the
    // user holds w (canStar, EXO-90550); never on a draft, which may have no message on
    // the server to carry the flag.
    canToggleFavorite() {
      return this.$emailConnectorMailBoxService.canStar(this.email.folder) && !this.isDraft;
    },
    /**
     * The owner of the shared mailbox this message is in, whose star it also sets
     * (EXO-90550) -- said on the star; empty in the user's own mailbox.
     *
     * @returns {String} the owner's name, or empty
     */
    starSharedOwner() {
      return this.$emailConnectorMailBoxService.sharedMailboxOfFolder(this.email.folder)?.ownerFullName || '';
    },
    /**
     * Whether this row sits in a folder the interface may only read (Trash, Spam),
     * which is what takes the swipe's delete/archive away from it. Off the ROW's own
     * folder, like canToggleFavorite above, and the same rule the row's context menu
     * reads.
     *
     * A mailbox somebody shared with the user takes it away too, where it has neither a
     * Trash nor an Archive to file into, or its rights do not let mail be taken out
     * (canDelete, canArchive) -- the same answers the row's context menu reads.
     *
     * @returns {Boolean} true when the swipe must offer nothing
     */
    readOnly() {
      return !this.$emailConnectorMailBoxService.canDelete(this.email.folder)
        && !this.$emailConnectorMailBoxService.canArchive(this.email.folder);
    },
    /**
     * Whether the row offers Archive and Delete as buttons on hover (EXO-91677): on the
     * rows the swipe would act on (neither a draft nor readOnly), off mobile, which has
     * the swipe, and out of select mode.
     *
     * @returns {Boolean} true when the buttons belong on the row
     */
    showQuickActions() {
      return !this.isMobile && !this.selectMode && !this.isDraft && !this.readOnly;
    },
    /**
     * Whether the row has actions to show in the date's place (EXO-91677): at least its
     * menu, everywhere but on mobile and in select mode.
     *
     * @returns {Boolean} true when the row has actions
     */
    rowActions() {
      return !this.isMobile && !this.selectMode;
    },
    /**
     * The width the date's slot keeps so the actions laid over it fit: 36px per button,
     * the size of the star's own box, for the menu's and, where offered, Archive's and
     * Delete's.
     *
     * @returns {String} the CSS width
     */
    rowActionsWidth() {
      return this.showQuickActions ? '108px' : '36px';
    },
    /**
     * Whether the actions stand in the date's place right now: while the row is hovered,
     * or holds the keyboard's focus -- which the pointer leaving does not take away
     * (isFocused) --, or its menu is open.
     *
     * @returns {Boolean} true when the actions show instead of the date
     */
    rowActionsShown() {
      return this.rowActions && (this.isHover || this.isFocused || this.menuOpen);
    },
    /**
     * The row's inline style: faded while its message is on its way into the mirror or
     * being dragged, and clipped while it is swiped. The drawer's content scrolls
     * sideways (ExoDrawer's overflow-x-auto), so the swiped content, translated past the
     * row's edge, would otherwise widen the whole list.
     *
     * @returns {Object} the style
     */
    rowStyle() {
      const style = {};
      if (this.absolute) {
        style.overflow = 'hidden';
      }
      if (this.email.refreshPending) {
        style.pointerEvents = 'none';
        style.opacity = 0.6;
      } else if (this.dragged) {
        style.opacity = 0.5;
      }
      return style;
    },
    /**
     * Whether the row is selected: every message it gathers, by folder and UID -- a row
     * of a search list is not selected because another folder's message shares a number
     * with it (EXO-90416).
     *
     * @returns {Boolean} true when selected
     */
    selected() {
      return this.selectionKeys.every(key => this.selectedEmails.includes(key));
    },
    /**
     * What selecting the row selects: the conversation's messages in the row's own
     * folder -- the ones its ⋮ menu's "Select" and its actions reach (threadRowsInFolder)
     * -- each under its own key. A row of a search list may gather a conversation's hits
     * from several folders; the others are rows of their own folders' concern.
     *
     * Off the ROWS rather than off their UIDs (EXO-90438): a key is not always made of a
     * UID. A DRAFT may have none at all -- and when the mailbox does not upload drafts to
     * the mail server none of them has one, so keyed by UID every unsent draft answered
     * to DRAFTS:null and ticking one lit them all. The row carries the local id the key
     * is built from; a list of UIDs has thrown it away.
     *
     * @returns {Array<String>} the selection keys
     */
    selectionKeys() {
      return this.$emailConnectorMailBoxService.threadRowsInFolder(this.email, this.thread).map(selectionKey);
    },
    /**
     * Whether the reader opened on this row, to light it: by the list's key when the row
     * is keyed by one (rowKey) -- a hit of another folder may share the UID --, by the
     * UID the list last opened otherwise.
     *
     * @returns {Boolean} true when it did
     */
    opened() {
      if (this.rowKey) {
        return this.openedKey === this.rowKey;
      }
      return this.openedEmailId === this.email.mailRemoteId;
    },
    /**
     * Whether the reader beside the list shows this row's message, for aria-current.
     *
     * @returns {Boolean} true when it does
     */
    inReader() {
      if (this.rowKey) {
        return this.opened;
      }
      return this.readerEmailId != null && this.threadIds.includes(this.readerEmailId);
    },
    backgroundClass() {
      if (this.isMobile) {
        return 'no-select';
      }
      if (this.expanded && (this.isHover || this.opened || this.selected)) {
        return 'grey-lighten1-background-opacity-3';
      }
      if (this.isHover) {
        return 'light-grey-background-color';
      }
      return '';
    },
    // A draft has no sender worth announcing — it is the user's own — and routinely
    // no subject either, so it is announced as what it is and by the fallback title
    // the row itself shows rather than by "from me about undefined".
    ariaLabel() {
      if (this.isDraft) {
        return `Open unsent draft about ${this.subject}`;
      }
      return `Open email from ${this.senderName} about ${this.email.subject}`;
    },
  },
  methods: {
    /**
     * Sends a swipe's action on the row as its ⋮ menu does: the conversation's messages
     * in the row's own folder (threadIdsInFolder), with that folder -- a row of a search
     * list may gather hits from several folders, and a bare UID would be resolved in the
     * listed folder, where the same number is another message (EXO-90416).
     *
     * @param {String} event the action's event
     * @returns {void}
     */
    emitForRow(event) {
      this.$root.$emit(event, this.$emailConnectorMailBoxService.threadIdsInFolder(this.email, this.thread), this.email.folder || 'INBOX');
    },
    emitSelect(selected) {
      // A thread selects/deselects as a whole, in the row's folder (see selectionKeys):
      // one select-email per message, with that folder -- and with the draft's own local
      // id when it has one, because that, not a UID it may not have, is what keys it
      // (EXO-90438). The event names the MESSAGE; the drawer builds the key from it, so
      // a key is still built in the one place that knows how.
      const folder = this.email.folder || 'INBOX';
      this.$emailConnectorMailBoxService.threadRowsInFolder(this.email, this.thread)
        .forEach(message => this.$root.$emit('select-email', {
          emailId: message.mailRemoteId,
          draftLocalId: message.draftLocalId,
          folder,
          selected,
        }));
    },
    // Favorite/unfavorite the whole row, i.e. every message of the thread in the row's
    // own folder: the flag is pushed to that folder, where only those UIDs mean these
    // messages -- the same scoping as the row's menu.
    toggleThreadFavorite() {
      this.$root.$emit('update-email-favorite-status', !this.threadFavorite,
        this.$emailConnectorMailBoxService.threadIdsInFolder(this.email, this.thread), this.email.folder || 'INBOX');
    },
    /**
     * Opens the row: ticks it in select mode; else hands the opening to the list when it
     * listens for it (EXO-90871) -- a search opens a hit its own way, pulling one outside
     * the local copy in first, the Suggestions view as a mail picked outside the list --;
     * else opens the draft, or the message in the reader beside the list or in the mail
     * drawer.
     *
     * @returns {void}
     */
    openDetail() {
      if (this.selectMode) {
        this.emitSelect(!this.selected);
      }
      else if (this.$listeners.open) {
        this.$emit('open');
      }
      else if (this.isDraft) {
        this.openDraft();
      }
      else {
        if (this.expanded) {
          this.$root.$emit('open-email-detail-content', this.email.mailRemoteId, this.email.folder || 'INBOX');
          this.$root.$emit('set-opened', this.email.mailRemoteId);
        }
        else {
          this.$root.$emit('open-email-detail-drawer', this.email.mailRemoteId, this.emails, this.syncInProgress, this.webmailUrl,
            false, false, this.email.folder || 'INBOX');
        }
      }
    },
    /**
     * Opens a draft, which means one of two different things — Gmail's rule, asked
     * for by name.
     *
     * A plain draft, a message that answers nothing, goes straight back to the
     * composer: there is no conversation to put it in and a reader would have one
     * item in it, the unfinished thing the user came back to write.
     *
     * A reply lands in the conversation it answers instead, where the reader already
     * renders it at the bottom as its own strip and it is resumed from there. Getting
     * there means opening the reader on the DRAFT's own row — deliberately, rather
     * than hunting the conversation for a real message to open it on: the reader only
     * ever needs the row's thread id, it fetches the conversation itself, and looking
     * for an anchor would mean a second thread request and a message that may be in
     * any folder. The one thing it costs is the toolbar's mail actions, which address
     * a message by IMAP UID and are hidden for a draft anchor for exactly the reason
     * every other mail action already stays off a draft row.
     *
     * @returns {void}
     */
    openDraft() {
      if (!this.draftHasConversation) {
        this.$root.$emit('resume-draft', this.email);
      }
      else if (this.expanded) {
        this.$root.$emit('open-email-thread-content', this.email);
        this.$root.$emit('set-opened', this.email.mailRemoteId);
      }
      else {
        this.$root.$emit('open-email-thread-drawer', this.email, this.emails, this.syncInProgress, this.webmailUrl);
      }
    },
    openActionMenuDrawer() {
      // The long press is a phone's only way into the row menu — the ⋮ is not rendered
      // there (see the template) — so what it may open is what the menu has to offer.
      //
      // For a draft that used to be nothing: every action in that menu addressed a
      // message by its IMAP UID, which a draft may not have, and none of them meant
      // anything for an unsent message. Discard changed that (EXO-90438): it addresses
      // the draft by its local id and is the one action that does mean something here,
      // so a draft row opens the menu again — with Discard, and with the Select that
      // leads to the same Discard on the bar. The menu itself withholds the rest on a
      // draft (canMove, canFavorite, inDrafts there), which is why the refusal does not
      // need repeating in this guard.
      if (!this.selectMode && !this.isSwiping) {
        this.$root.$emit('open-email-action-menu-drawer', this.email, this.thread);
      }
    },
    async reset() {
      this.absolute = false;
      await this.$nextTick();
      this.left = 0;
      this.movingLeft = false;
      this.startEvent = null;
      this.minWidth = 0;
      this.isSwiping = false;
    },
    async moveStart() {
      if (this.absolute) {
        return;
      }
      await this.reset();
      this.minWidth = Math.max(this.minWidth, this.$refs?.mail?.$el?.offsetWidth);
    },
    moveEnd() {
      // Delete and archive both address messages by IMAP UID, and a draft that has
      // not been uploaded has none. Discarding a draft is its own action, in the
      // composer, where the user can see what they are throwing away.
      //
      // A Trash row is refused for a different reason: delete and archive both mean
      // moving the message somewhere it already is, and the Trash has its own two
      // actions for what can still be done to it. The row snaps back instead — the
      // same nothing a swipe on a draft already does.
      if (this.isDraft || this.readOnly) {
        this.reset();
        return;
      }
      const deleteEmail = this.left > 0;
      const confirm = Math.abs(this.left) > (this.minWidth / 2);
      // Each direction asks its own destination (EXO-90548): a shared mailbox with no
      // Trash takes no delete swipe, one with no Archive no archive swipe.
      const service = this.$emailConnectorMailBoxService;
      const allowed = deleteEmail ? service.canDelete(this.email.folder) : service.canArchive(this.email.folder);
      if (confirm && allowed) {
        if (deleteEmail) {
          this.emitForRow('delete-email');
        } else {
          this.emitForRow('archive-email');
        }
      } else {
        this.reset();
      }
    },
    moveSwipe(event) {
      if (this.selectMode) {
        return;
      }
      if (!this.startEvent) {
        this.startEvent = event;
        return;
      }
      const deltaX = event.touchmoveX - this.startEvent.touchmoveX;
      if (!this.absolute && Math.abs(deltaX) > 10) {
        this.absolute = true;
        this.isSwiping = true;
      }
      if (!this.absolute) {
        return;
      }
      this.left = deltaX;
      this.movingLeft = this.left < 0;
    },
    /**
     * The focus entered the row: lit, and its avatar shows as the checkbox -- kept there
     * while the pointer is away only when the keyboard brought the focus.
     *
     * @returns {void}
     */
    onFocusIn() {
      if (!this.isMobile) {
        this.isHover = true;
        // A click focuses the row too; only the keyboard's focus keeps the checkbox
        // once the pointer has gone, or the row open in the reader would keep one.
        this.isFocused = !this.pointerDown;
      }
      this.pointerDown = false;
    },
    /**
     * The keyboard focus moved: the row is unlit, and its checkbox gives way to the
     * avatar again, only once the focus has left the row -- not when it moves from the
     * row to its own checkbox, which the swap would otherwise destroy under it.
     *
     * @param {FocusEvent} event the focusout event
     * @returns {void}
     */
    onFocusOut(event) {
      if (this.isMobile || (event?.relatedTarget && this.$el.contains(event.relatedTarget))) {
        return;
      }
      this.isHover = false;
      this.isFocused = false;
    },
    onSelectChange(value) {
      this.emitSelect(value);
    },
    /**
     * A tap on the avatar while it shows as the sender's picture -- a phone, with no
     * hover to turn it into the checkbox: ticks the row, or unticks it, and enters
     * select mode. A click on the checkbox itself never reaches here (its click.stop).
     *
     * @returns {void}
     */
    onAvatarClick() {
      if (!this.email.refreshPending) {
        this.emitSelect(!this.selected);
      }
    },
    /**
     * The avatar's keyboard counterpart of its tap: Enter or Space pressed on the avatar
     * box itself ticks or unticks the row, as a tap does. A key pressed in the checkbox
     * inside is the checkbox's own, and is left to it.
     *
     * @param {KeyboardEvent} event the keydown event
     * @returns {void}
     */
    onAvatarKeydown(event) {
      if (event.target === event.currentTarget && (event.key === 'Enter' || event.key === ' ')) {
        event.preventDefault();
        this.onAvatarClick();
      }
    },
    /**
     * Starts dragging the row -- or the selection it belongs to (dragPayloadOfRow) --
     * and tells the drawer what is dragged, which the folder column needs during the
     * drag. A row that may not be dragged now (a selection across folders) refuses.
     *
     * @param {DragEvent} event the dragstart event
     * @returns {void}
     */
    onDragStart(event) {
      const row = {
        email: this.email,
        thread: this.thread,
        selectMode: this.selectMode,
        selectedEmails: this.selectedEmails,
        emails: this.emails,
      };
      const payload = this.canDrag && dragPayloadOfRow(row);
      if (!payload) {
        event.preventDefault();
        return;
      }
      // The picture counts the rows the user dragged, the payload every message they hold.
      startDrag(event, payload, dragLabel(draggedRowCount(row), this.$t.bind(this)));
      this.$root.$emit('email-drag-start', payload);
    },
    /**
     * Ends the drag, dropped or not; the pointer is no longer over the row.
     *
     * @returns {void}
     */
    onDragEnd() {
      this.isHover = false;
      this.pointerDown = false;
      this.$root.$emit('email-drag-end');
    },
  }
};
</script>
