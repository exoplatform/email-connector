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
    id="emailBoxDrawer"
    ref="emailBoxDrawer"
    app-name="email"
    v-model="emailBoxDrawer"
    right
    allow-expand
    full-app-left-class="second-panel-background"
    :drawer-width="drawerWidth"
    @expand-updated="updateExpand"
    :loading="loading || syncInProgress || (searchActive && (searchServerRunning || searchLocalRunning)) || readerLoading || scheduledLoading || suggestionsLoading || (loadingEmail && readerPartial)"
    :confirm-close="activeDownload"
    :go-back-button="canGoBack"
    :confirm-close-labels="{
      title: $t('emailConnector.mailBox.attachment.download.confirmAbort.title'),
      message: $t('emailConnector.mailBox.attachment.download.confirmAbort.message'),
      ok: $t('emailConnector.mailBox.attachment.download.confirmAbort.button.yes'),
      cancel: $t('emailConnector.mailBox.attachment.download.confirmAbort.button.no')
    }"
    @go-back="cancelSelectMode"
    @confirm-close="onAbortDownloadConfirmed"
    @closed="close"
    @mousedown.native="onListNavigationPointerDown"
    style="outline: none;"
    class="no-box-shadow">
    <template #title>
      <div v-if="!hasFullAppLeft" :class="{ 'd-flex align-center': selectMode }">
        <!-- The mailbox switcher (delegation plan 7.3): the plain title while nothing
             is shared with the user, a menu of their mailboxes once something is. -->
        <email-connector-mail-box-switcher
          v-if="!selectMode"
          :title="title"
          :suffix="titleSuffix"
          :own-address="ownAddress"
          :own-unread-count="ownInboxUnread"
          @switch="onSwitchMailbox" />
        <!-- In selection mode the count is the select-all row's alone, above the list:
             the header keeps its room for the back arrow and the actions. -->
        <span v-else></span>
      </div>
      <div v-else>
        <span></span>
      </div>
    </template>
    <template v-if="hasFullAppLeft" #fullAppLeftTitle>
      <v-btn
        v-if="selectMode"
        icon
        @click="cancelSelectMode">
        <v-icon size="20">
          {{ $vuetify.rtl && 'fa fa-arrow-right' || 'fa fa-arrow-left' }}
        </v-icon>
      </v-btn>
      <!-- Folds the folder column to an icon rail and back (EXO-90415). -->
      <v-btn
        v-else
        :title="navigationToggleLabel"
        :aria-label="navigationToggleLabel"
        :aria-expanded="String(!navigationRail)"
        class="ms-n2 me-1"
        icon
        @click="toggleNavigationRail">
        <v-icon size="20" class="icon-default-color">fa-bars</v-icon>
      </v-btn>
      <div class="d-flex align-center justify-space-between width-full">
        <email-connector-mail-box-switcher
          v-if="!selectMode"
          :title="title"
          :suffix="titleSuffix"
          :own-address="ownAddress"
          :own-unread-count="ownInboxUnread"
          @switch="onSwitchMailbox" />
        <span v-else></span>
        <email-connector-mail-box-drawer-actions
          :emails="listedEmails"
          class="d-flex align-center"
          :webmail-url="webmailUrl"
          :selected-emails="selectedEmails"
          :select-mode="selectMode"
          :current-folder="currentFolder"
          :available-folders="availableFolders"
          :namespace-folders="namespaceFolders"
          :categories="emailCategories"
          :category-view-id="categoryViewId"
          :sync-in-progress="syncInProgress"
          hide-views
          sync-button />
      </div>
    </template>
    <template #titleIcons>
      <div v-if="hasFullAppLeft">
        <!-- Not on a draft the reader was opened on: its mail actions address a message
             by IMAP UID, which a draft may not have (see the list item's openDraft). -->
        <email-connector-mail-box-drawer-list-item-detail-actions
          v-if="email && !email.draftLocalId && !selectEmailPlaceHolder"
          :email="email"
          :thread="threadContext" />
      </div>
      <email-connector-mail-box-drawer-actions
        v-else-if="!syncBlocked"
        class="d-flex align-center"
        :emails="listedEmails"
        :webmail-url="webmailUrl"
        :selected-emails="selectedEmails"
        :select-mode="selectMode"
        :current-folder="currentFolder"
        :available-folders="availableFolders"
        :namespace-folders="namespaceFolders"
        :categories="emailCategories"
        :category-view-id="categoryViewId"
        :folder-counts="folderCounts"
        :category-unread-counts="categoryUnreadCounts"
        :sync-in-progress="syncInProgress" />
    </template>
    <!-- The left pane in full screen: the folder column, then the list, each scrolling
         on its own so the folders stay put while the list moves (EXO-90415). Always on
         screen once expanded, an empty folder included: the column is how the user
         leaves it. The list -- folder or search results -- is on the pane's shade over
         the drawer background, like exo-drawer's header strip above it (full-app-left-class):
         the platform's second panel background, per display version; the column is a shade darker
         (NAVIGATION_BACKGROUND), a divider between them, open and as a rail; the reader
         beside the pane stays white. An empty list says so in the
         list, under its chips, not in the reader. The chips row and the column's first
         row share one height (LIST_TOP_ROW_HEIGHT), so they sit on one line. -->
    <template v-if="hasFullAppLeft" #fullAppLeftContent>
      <div class="d-flex flex-row fill-height">
        <email-connector-mail-box-drawer-navigation
          :folders="availableFolders"
          :namespace-folders="namespaceFolders"
          :current-folder="currentFolder"
          :categories="emailCategories"
          :category-view-id="categoryViewId"
          :folder-counts="folderCounts"
          :category-unread-counts="categoryUnreadCounts"
          :rail="navigationRail"
          :drag-source="emailDrag"
          :style="{ width: navigationWidth, minWidth: navigationWidth, backgroundColor: NAVIGATION_BACKGROUND }"
          class="flex-grow-0 flex-shrink-0 fill-height overflow-y-auto overflow-x-hidden border-box-sizing" />
        <!-- The dividers the user drags (EXO-90575); a rail has a fixed width. -->
        <v-divider v-if="navigationRail" vertical />
        <email-connector-mail-box-column-separator
          v-else
          :value="shownColumnWidths.navigation"
          :min="navigationColumnRange.min"
          :max="navigationColumnRange.max"
          :label="$t('emailConnector.mailBox.list.drawer.columnSeparator.folders')"
          @resize="resizeNavigationColumn"
          @commit="rememberColumnWidths"
          @reset="resetNavigationColumn" />
        <div
          ref="expandedListPane"
          class="flex-grow-1 flex-shrink-1 fill-height overflow-y-auto overflow-x-hidden"
          style="min-width: 0;">
          <!-- Whose mailbox this is, before anything else in the list (plan 7.6), and
               under it the owner's absence dates when she is away (EXO-90651): one
               pinned block, so the two bands do not pin over each other. -->
          <div
            v-if="currentSharedMailbox"
            class="white"
            style="position: sticky; top: 0; z-index: 3;">
            <email-connector-shared-mailbox-band :entry="currentSharedMailbox" />
            <email-connector-absence-band :shared-mailbox="currentSharedMailbox" />
          </div>
          <!-- The user's own automatic reply (EXO-90642) and forward (EXO-90656), on their
               own mailbox only: one pinned block, so the two bands do not pin over each
               other. -->
          <div
            v-else
            class="white"
            style="position: sticky; top: 0; z-index: 3;">
            <email-connector-absence-band />
            <email-connector-forwarding-band />
          </div>
          <!-- The search row (EXO-90838): the chips, or the search field, and the
               search and advanced search buttons; the Scheduled view has none. -->
          <email-connector-mail-box-search-bar
            v-if="!scheduledView"
            v-bind="searchBarProps"
            :row-style="{ minHeight: LIST_TOP_ROW_HEIGHT }"
            row-class="full-width border-box-sizing application-border application-border-radius px-3"
            class="full-width"
            v-on="searchBarListeners" />
          <email-connector-mail-box-drawer-search-results
            v-if="searchActive"
            ref="expandedSearchResults"
            :results="mergedSearchResults"
            :opened-key="openedSearchKey"
            :total-matches="searchTotalMatches"
            :server-searching="searchServerRunning"
            :server-error="searchServerError"
            :shared-mailbox="!!currentSharedMailbox"
            :offer-server-search="offerServerSearch"
            :local-searching="searchLocalRunning"
            :scanned="searchScanned"
            :select-mode="selectMode"
            :selected-emails="selectedEmails"
            :drag-source="emailDrag"
            :folders="folders"
            expanded
            @open-result="openSearchResult"
            @search-server="searchWholeMailbox" />
          <!-- The Scheduled view (EXO-90434): its own list, no chips. -->
          <email-connector-mail-box-scheduled-list
            v-else-if="scheduledView"
            :signal="scheduledViewSignal"
            compact
            @loading="scheduledLoading = $event" />
          <!-- The Suggestions view (EXO-90851): its own list, narrowed by the Favorites
               and Unread chips as a folder's (EXO-90892). Its row of the mail the reader
               shows is lit, and the arrow keys walk it, as the search results (EXO-90875). -->
          <email-connector-mail-box-suggestions-list
            v-else-if="suggestionsView"
            ref="expandedSuggestionsList"
            :emails="suggestionMails"
            :reader-key="openedSearchKey"
            :select-mode="selectMode"
            :selected-emails="selectedEmails"
            :drag-source="emailDrag"
            :folders="folders"
            :filtered="hasActiveFilters"
            compact
            @loading="suggestionsLoading = $event"
            @clear-filters="clearFilters" />
          <template v-else>
            <email-connector-mail-box-drawer-content
              v-if="hasEmails"
              ref="expandedListContent"
              :emails="emails"
              :email="email"
              :selected-emails="selectedEmails"
              :select-mode="selectMode"
              :indeterminate="indeterminate"
              :drag-source="emailDrag"
              expanded
              @update:selected-emails="setSelectedEmails" />
            <!-- Not before the list has answered: expanding before the first load
                 must not flash "No email in Inbox". -->
            <email-connector-mail-box-drawer-no-email
              v-else-if="emailBox && !loading"
              :folder-name="folderLabelOf(currentFolder)"
              :filtered="hasActiveFilters"
              compact
              @clear-filters="clearFilters" />
            <div
              v-if="customFolderWindow"
              class="caption text-sub-title text-center py-2">
              {{ $t('emailConnector.mailBox.list.drawer.folder.custom.window', { 0: customFolderWindow }) }}
            </div>
          </template>
        </div>
        <email-connector-mail-box-column-separator
          :value="shownColumnWidths.list"
          :min="listColumnRange.min"
          :max="listColumnRange.max"
          :label="$t('emailConnector.mailBox.list.drawer.columnSeparator.list')"
          placement="end"
          @resize="resizeListColumn"
          @commit="rememberColumnWidths"
          @reset="resetListColumn" />
      </div>
    </template>
    <!-- Opened on a shared mailbox, the band says whose it is while its list is still
         on its way (plan 7.6: the deep link shows it before the list loads). -->
    <template v-if="emailBoxDrawer && (!loading || (currentSharedMailbox && !expanded))" #content>
      <div
        v-if="currentSharedMailbox && !expanded"
        class="white"
        style="position: sticky; top: 0; z-index: 3;">
        <email-connector-shared-mailbox-band :entry="currentSharedMailbox" />
        <email-connector-absence-band :shared-mailbox="currentSharedMailbox" />
      </div>
      <div
        v-else-if="!currentSharedMailbox && !expanded"
        class="white"
        style="position: sticky; top: 0; z-index: 3;">
        <email-connector-absence-band />
        <email-connector-forwarding-band />
      </div>
      <template v-if="!loading">
        <!-- The search row (EXO-90838): one row for the list and for the search results,
             so the field keeps the focus when the first character turns the list into
             results. -->
        <email-connector-mail-box-search-bar
          v-if="!syncBlocked && !expanded && !scheduledView"
          v-bind="searchBarProps"
          row-class="full-width border-box-sizing application-border application-border-radius py-3 px-3"
          class="full-width"
          v-on="searchBarListeners" />
        <v-list-item v-if="syncBlocked" class="full-height align-center">
          <v-list-item-content>
            <v-icon
              size="60"
              class="orange--text text--darken-2">
              fas fa-exclamation-triangle
            </v-icon>
            <v-list-item-title class="text-wrap mt-5 mb-0">
              {{ managed ? $t('emailConnector.mailBox.list.drawer.sync.blocked.managed') : $t('emailConnector.mailBox.list.drawer.sync.blocked.reconnect') }}
            </v-list-item-title>
            <!-- A managed user's mailbox is the organisation's: there are no settings of
                 theirs to check, and the server refuses their edits (EXO-90836). -->
            <div v-if="!managed" class="mt-8">
              <v-btn
                @click="checkSetting"
                class="btn btn-primary body-2">
                {{ $t('emailConnector.mailBox.list.drawer.sync.blocked.checkSetting') }}
              </v-btn>
            </div>
          </v-list-item-content>
        </v-list-item>
        <template v-else-if="searchActive && !expanded">
          <email-connector-mail-box-drawer-search-results
            ref="searchResults"
            :results="mergedSearchResults"
            :total-matches="searchTotalMatches"
            :server-searching="searchServerRunning"
            :server-error="searchServerError"
            :shared-mailbox="!!currentSharedMailbox"
            :offer-server-search="offerServerSearch"
            :local-searching="searchLocalRunning"
            :scanned="searchScanned"
            :select-mode="selectMode"
            :selected-emails="selectedEmails"
            :folders="folders"
            @open-result="openSearchResult"
            @search-server="searchWholeMailbox" />
        </template>
        <!-- Full screen: the reader. With nothing open it shows the "select an email"
             placeholder while the list beside it holds something to select, and nothing
             over an empty list, which says so itself (EXO-90415). -->
        <template v-else-if="expanded">
          <email-connector-mail-box-drawer-multi-select-email
            v-if="selectMode"
            :emails="listedEmails"
            :selected-emails="selectedEmails" />
          <template v-else-if="selectEmailPlaceHolder">
            <email-connector-mail-box-drawer-select-email v-if="navigationEmails.length" />
          </template>
          <!-- The reader tells the header which conversation it is showing, so the
               title bar above can act on the exchange rather than on the one message
               that was clicked. This drawer holds both of them and is the only place
               the value can pass between them. -->
          <email-connector-mail-box-drawer-thread-content
            v-else
            :email="email"
            :emails="readerEmails"
            expanded-drawer
            :defer-thread-read="autoOpenReadPending"
            @thread-context="threadContext = $event"
            @loading="readerLoading = $event"
            @opened-partial="readerPartial = $event" />
        </template>
        <email-connector-mail-box-scheduled-list
          v-else-if="scheduledView"
          :signal="scheduledViewSignal"
          @loading="scheduledLoading = $event" />
        <email-connector-mail-box-suggestions-list
          v-else-if="suggestionsView"
          ref="suggestionsList"
          :emails="suggestionMails"
          :select-mode="selectMode"
          :selected-emails="selectedEmails"
          :folders="folders"
          :filtered="hasActiveFilters"
          @loading="suggestionsLoading = $event"
          @clear-filters="clearFilters" />
        <template v-else>
          <template v-if="hasEmails">
            <email-connector-mail-box-drawer-content
              ref="listContent"
              :emails="emails"
              :selected-emails="selectedEmails"
              :select-mode="selectMode" 
              :indeterminate="indeterminate"
              :sync-in-progress="syncInProgress"
              :webmail-url="webmailUrl"
              @update:selected-emails="setSelectedEmails" />
            <!-- A custom folder is a recent-activity mirror, not a copy, and the list says
                 so rather than letting an older message look lost. -->
            <div
              v-if="customFolderWindow"
              class="caption text-sub-title text-center py-2">
              {{ $t('emailConnector.mailBox.list.drawer.folder.custom.window', { 0: customFolderWindow }) }}
            </div>
          </template>
          <email-connector-mail-box-drawer-no-email v-else />
        </template>
      </template>
    </template>
  </pinneable-drawer>
</template>

<script>
import { selectionKey } from '../../js/EmailConnectorMailBoxSelection.js';
import { LIST_TOP_ROW_HEIGHT, SCHEDULED_VIEW, isScheduledView, SUGGESTIONS_VIEW, isSuggestionsView, isMailboxView, withSuggestionsView, SHARED_INBOX_TYPE, SHARED_FOLDER_TYPE, canMarkReadIn, isDestructiveActionConfirmed,
  loadSharedMailboxes, setCurrentSharedMailbox, sharedMailboxById, sharedMailboxOfFolder, sharedMailboxState, CATEGORY_COUNTS_NEEDED_EVENT } from '../../js/EmailConnectorMailBoxService.js';
import listNavigationMixin, { firstOpenableThread, searchRows, threadIndexOf, threadRows } from '../../js/EmailConnectorMailBoxListNavigation.js';
import emailDragMixin from '../../js/EmailConnectorMailBoxEmailDragMixin.js';
import columnWidthsMixin, { DEFAULT_LIST_WIDTH_PX } from '../../js/EmailConnectorMailBoxColumnWidths.js';
import advancedSearchMixin from '../../js/EmailConnectorMailBoxAdvancedSearchMixin.js';
import { listedRowMatches } from '../../js/EmailConnectorMailBoxSearchCriteria.js';
import { onDecidedOutsideMailbox, refreshKnownWaitingSuggestions, refreshWaitingSuggestions, waitingSuggestionMails, waitingSuggestionTotal } from '../../js/EmailConnectorMailFilters.js';
import { SENDER_LOGO_FOUND_EVENT, SENDER_ROWS_VERIFIED_EVENT, markSenderRowsVerified, refreshSenderDomain } from '../../js/EmailConnectorSenderAvatars.js';

// The drawer's width in its narrow layout: exo-drawer's own default, which is also the
// full-screen list's default width.
const LIST_WIDTH_PX = DEFAULT_LIST_WIDTH_PX;

// The full-screen folder column (EXO-90415) and list are as wide as the user dragged
// them (EXO-90575, columnWidthsMixin), the column 56 px as a rail
// (its NAVIGATION_RAIL_WIDTH_PX). The left pane is exo-drawer's drawerWidth -- it has two
// columns in full screen, no third -- so it is the column's width plus the list's: 620 px
// with the column open, 476 px as a rail, until the user drags a divider.

// Below this window width the column starts as a rail: at 1280 px the reader would get
// some 660 px beside an open column.
const NAVIGATION_RAIL_BELOW_WIDTH_PX = 1440;

// The folders the column counts the unread mail of, and the ones it counts in full
// (EXO-90415), Outlook's choice, agreed with the PO. The spam is read-only here
// (isReadOnlyFolder): opening a message there reads nothing, so its count follows the
// server's \Seen alone, at the next load.
const UNREAD_COUNTED_FOLDERS = ['INBOX', 'JUNK'];

const TOTAL_COUNTED_FOLDERS = ['DRAFTS', SCHEDULED_VIEW, SUGGESTIONS_VIEW];

// The folders the mailbox may be opened on from outside it: the built-ins, the Scheduled
// view among them -- the scheduled-mail failure notification opens it (EXO-90434) --, and
// the Suggestions view, which the waiting-suggestions notification opens (EXO-90851).
const OPENABLE_FOLDERS = ['INBOX', 'SENT', 'ARCHIVE', 'DRAFTS', 'TRASH', 'JUNK', SCHEDULED_VIEW, SUGGESTIONS_VIEW];
// The key of a favorite toggled here: a UID names a message within one folder only.
const favoriteKey = (folder, mailRemoteId) => `${folder || 'INBOX'}/${mailRemoteId}`;

// What the settings' folders drawer says when the folder list may have changed: a
// folder created or renamed (its name drawer), one deleted or opted in or out, the
// drawer closed.
const FOLDERS_CHANGED_EVENTS = ['email-folders-list-changed', 'email-folders-saved', 'email-folders-updated'];

// The App Center badge push: the one word the server sends every page when a badge's
// count moved (app-center's ApplicationBadgeWebSocketService sends the WebSocket frame,
// and social's $socialWebSocket turns it into this document event,
// {detail: {message: {badgeName}}}), and this add-on's own badge, as
// EmailApplicationBadgePlugin names it (EXO-90628).
const BADGE_UPDATED_EVENT = 'appcenter.badge.updated';
const EMAIL_UNREAD_BADGE = 'emailUnread';

// The CometD channel app-center sends its badge pushes on (its
// ApplicationBadgeWebSocketService's COMETD_CHANNEL). A page subscribes to it only once an App Center badge is mounted on it
// -- a pinned or topbar application carrying one, or the launcher opened once -- and the
// detached tab (the app-viewer page) mounts none: the mailbox subscribes itself, on every
// page (EXO-90628).
const APP_CENTER_BADGE_CHANNEL = '/eXo/Application/AppCenter/Badge';

// The folder column's shade: a light grey veil over the pane, so the column is darker
// than the list -- the platform's greyColorLighten1Opacity2 tint (its default: #707070
// at 8 %, the family of the opened row's 20 %), read from the skin's variable as the
// centralized skin wants, its default spelled out. Inline, as the add-on has no CSS
// loader and no platform helper class carries this tint (EXO-90415, PO feedback).
const NAVIGATION_BACKGROUND = 'var(--allPagesGreyColorLighten1Opacity2, rgba(112, 112, 112, 0.08))';

// Where the user's own choice of column or rail is kept, in this browser only.
const NAVIGATION_RAIL_STORAGE_KEY = 'emailConnector.mailBox.navigationRail';

/**
 * A folder of a shared mailbox as the folder lists read it: its key, role and name, its
 * place in the owner's tree -- the owner's full name and delimiter -- and whether the
 * user may read it (EXO-90839).
 *
 * @param {Object} folder the folder as the switcher entry lists it
 * @returns {Object} the folder descriptor
 */
function sharedFolderView(folder) {
  return {
    key: folder.key,
    type: SHARED_FOLDER_TYPE,
    role: folder.role,
    displayName: folder.displayName,
    path: folder.path,
    delimiter: folder.delimiter,
    // False for a folder the share lets the user see but not read: a label only.
    readable: folder.readable !== false,
    syncEnabled: true,
  };
}

/**
 * Whether a folder of a shared mailbox holds, at any depth, a folder the user may read --
 * what keeps a folder the user may only see in the lists, as the label its folders nest
 * under.
 *
 * @param {Object} folder the folder as the switcher entry lists it
 * @param {Array} folders the shared mailbox's folders
 * @returns {Boolean} true when a readable folder is inside it
 */
function holdsReadableFolder(folder, folders) {
  if (!folder?.path || !folder.delimiter) {
    return false;
  }
  const prefix = `${folder.path}${folder.delimiter}`;
  return folders.some(candidate => candidate.readable && candidate.path?.startsWith(prefix));
}

/**
 * Whether the folder column starts as a rail: the user's last choice in this browser,
 * else a rail on a window narrower than NAVIGATION_RAIL_BELOW_WIDTH_PX. The storage may
 * be unavailable (a private window, blocked site data): then the width decides.
 *
 * @returns {Boolean} true to start as a rail
 */
function initialNavigationRail() {
  try {
    const stored = window.localStorage.getItem(NAVIGATION_RAIL_STORAGE_KEY);
    if (stored === 'true' || stored === 'false') {
      return stored === 'true';
    }
  } catch (e) {
    // No storage: the width decides.
  }
  return window.innerWidth < NAVIGATION_RAIL_BELOW_WIDTH_PX;
}

// Categorization runs after the sync reports done, in batches, and a large mailbox takes
// several minutes. Two numbers govern how long the drawer keeps watching for the results.

// Give up after this long even if categories are still arriving, so a mailbox with
// categorization switched off never polls indefinitely.
const CATEGORY_WATCH_MAX_MS = 600000;

// Stop once nothing new has landed for this many consecutive polls (2s each, so ~60s).
// It has to comfortably exceed the gap between two batches finishing: at three polls the
// first lull between batches looked like the end and the drawer stopped after one batch.
const CATEGORY_WATCH_QUIET_POLLS = 30;

// How long the drawer keeps a row the server has not listed yet -- one an Undo put back,
// one a "Move to..." filed into its destination -- and polls for the server's own: the
// budget the service gives the background re-read, restated -- one second's coalescing
// delay, then 35 retries five seconds apart while a running sync holds the mailbox
// (176 s, the last of 36 attempts at 1 + 5x35 s), then the window itself (near 8.5 s at
// the shipped 1000 cached inbox rows, 42 s at the administrator's 5000). A row still
// unbacked past this is dropped:
// the re-read failed, or the administrator withdrew it, and an honest empty list beats
// a row nothing can act on. The message surfaces at the folder's next scheduled check
// either way (see undoMove and moveEmails).
const REFRESH_WATCH_MAX_MS = 240000;
// A watch armed for the WHOLE budget by a partly failed undo also stands down after
// this many polls in which the listed folder's row count did not move: with no
// remembered row to wait for, a folder that stopped changing has nothing left to show
// it. The count is sized on the budget above, not on the category watch's 30: the
// listed count legitimately stands still through the whole worst case that budget
// enumerates -- 1 s of coalescing, the 176 s a running sync may hold the mailbox, then
// the re-read window itself, 42 s at the administrator's 5000 rows: 218 s -- so the
// escape sits past it (the counter starts at the arming poll, which only records the
// baseline, so it reaches 115 on the 116th poll, 232 s) and only trims the last 8 s.
// The ordinary watch keeps its own end -- its remembered rows listed, or the budget --
// which is the window those rows are kept for.
const REFRESH_WATCH_QUIET_POLLS = 115;
// The server's cap on the Message-IDs one undo request may name -- the same number as
// EmailBoxService.UNDO_MAX_MESSAGE_IDS, and nothing but this comment binds the two:
// change one, change the other (the server's Javadoc says the same). Each id costs the
// server a serial IMAP SEARCH on the request thread. A move that filed more rows than
// this from one folder gets no Undo offered rather than an Undo the server refuses.
const UNDO_MAX_MESSAGE_IDS = 200;

// How long typing must pause before the whole-mailbox server search fires; the
// instant local matches don't wait for it.
const SEARCH_DEBOUNCE_MS = 400;

// How many server hits to page in (the server returns the newest matches).
const SEARCH_PAGE_SIZE = 20;

// A fetch refused mid-sync (HTTP 409) is retried once after this pause; the sync
// window it collides with is short-lived.
const SEARCH_FETCH_RETRY_MS = 3000;

export default {
  mixins: [listNavigationMixin, emailDragMixin, columnWidthsMixin, advancedSearchMixin],
  data() {
    return {
      emailBoxDrawer: false,
      emailBox: null,
      loading: false,
      syncInProgress: false,
      categoryWatchDeadline: null,
      lastCategoryCount: 0,
      stableCategoryPolls: 0,
      webmailUrl: null,
      refreshInterval: null,
      activeDownload: null,
      // The selected messages, as selection keys (folder and UID, see selectionKey).
      selectedEmails: [],
      selectMode: false,
      expanded: false,
      // exo-drawer's own expand flag, followed at once rather than 200 ms late like
      // `expanded`: the drawer's width follows it, and a width following `expanded`
      // would leave the narrow drawer 620 px wide for 200 ms after a collapse.
      layoutExpanded: false,
      // Whether the full-screen folder column is folded to an icon rail (EXO-90415).
      navigationRail: initialNavigationRail(),
      // The user's own address and INBOX unread count, for the switcher's "My mailbox"
      // entry: the count is the last one the user's own listing gave.
      ownAddress: '',
      ownInboxUnread: 0,
      // Whether managed mode keeps the user on the designated connector, read with the
      // setting: a blocked sync then offers no settings to check (EXO-90836).
      managed: false,
      NAVIGATION_BACKGROUND,
      // The chips row's height, which the folder column's first row shares.
      LIST_TOP_ROW_HEIGHT,
      // The unread mail read or unread here since the folder list was last loaded, by
      // folder: the counts the server gave move with the user's own reads until the
      // next load brings its own.
      unreadAdjustments: {},
      // Each category's id with its subcategories', by category id: what a category's
      // unread count is matched against, as its view is (selectedCategoryIds).
      categorySubtrees: {},
      email: null,
      // The wide layout's own reader: the opened message's request is pending, the
      // reader is reading the conversation, and whether it still shows the opened
      // message as its bare list row. Together they drive the header's loading bar the
      // way the detail drawer's do, while `loading` keeps hiding the content only when
      // there is nothing to show yet.
      loadingEmail: false,
      readerLoading: false,
      readerPartial: false,
      // The Scheduled view's list is waiting on the server (EXO-90434): relayed to this
      // drawer's header bar, the only loading bar there is (EXO-90412).
      scheduledLoading: false,
      // The same for the Suggestions view's list (EXO-90851).
      suggestionsLoading: false,
      // A mail opened from outside the mailbox (the global Favorites drawer) is
      // pinned open: it is legitimately absent from the listed window, and a list
      // reload must not take the reader back from the user. Cleared as soon as they
      // open something themselves, or close the drawer.
      pinnedEmail: false,
      selectEmailPlaceHolder: false,
      // The conversation the reader below is showing — {threadId, messages, subject} —
      // relayed to the toolbar in the title bar, which is a sibling of the reader and
      // would otherwise only ever see the single opened message. Null until the reader
      // has loaded something, and cleared whenever it stops showing one.
      threadContext: null,
      // The category VIEW: picking a category in the ⋮ menu switches the list to
      // it, the way picking Sent or Archive does — single selection, left by
      // selecting a folder (or re-picking the same category). Holds the id, or
      // null outside any category view. The Important chip above the list is a
      // SHORTCUT to this same state for the Important category — one state, two
      // controls, so the chip, the menu highlight and the title always agree.
      categoryViewId: null,
      // The active category view expanded to its subcategories, which is what
      // rows are matched against.
      selectedCategoryIds: [],
      // The add-on's own categories ({id, name, nameId, icon}), fetched once.
      emailCategories: [],
      // Whether the user toggled any filter or view (chip, folder or menu
      // category) since the drawer opened; the "open on Important" default
      // only applies while false.
      filtersTouched: false,
      deletedEmailIds: [],
      archivedEmailIds: [],
      // The Trash actions' optimistic removals, kept apart from the two above only so
      // each list stays readable — they are filtered out of the listing all the same.
      restoredEmailIds: [],
      purgedEmailIds: [],
      junkedEmailIds: [],
      unjunkedEmailIds: [],
      // {folder, id} pairs, not bare UIDs like the lists above -- see the emails() filter.
      movedEmailIds: [],
      // The rows shown in a folder before the server's mirror holds them: the ones an
      // Undo put back where they came from, and the ones a "Move to..." filed into its
      // destination -- the move's optimistic removal above, mirrored in the folder the
      // messages went to. The server re-reads that folder in the background (seconds;
      // minutes behind a running sync); until then each remembered row carries its
      // folder and its expiry, renders inert (refreshPending), and gives way to the
      // server's row for the same message (same folder, same Message-ID) as soon as a
      // reload lists one. See undoMove and moveEmails.
      refreshPendingRows: [],
      refreshWatchDeadline: null,
      // Whether the watch polls for its whole budget rather than until the listed
      // folder holds no remembered row: set by a PARTLY failed undo, whose rows all
      // left the listing (which of them went back is not the drawer's to guess) while
      // some of them are on their way into the mirror.
      refreshWatchUntilDeadline: false,
      // The listed folder's row count at the previous poll of the remembered-rows watch,
      // and how many polls in a row it did not move.
      refreshWatchListedCount: null,
      refreshWatchQuietPolls: 0,
      currentFolder: 'INBOX',
      // The favorite view: list only the messages carrying the mail server's
      // \Flagged flag, in the listed folder. Toggled from the chip row.
      favoriteOnly: false,
      // The unread view: hide already-read messages. Purely client-side over the
      // loaded window, like the category filters. Toggled from the chip row.
      unreadOnly: false,
      searchTerm: '',
      searchServerResults: [],
      searchTotalMatches: 0,
      searchServerRunning: false,
      searchServerError: false,
      searchRequestId: 0,
      searchOpening: false,
      // The full-screen reader was opened with nothing chosen while the list was still
      // on its way: the first mail opens as soon as it lands, unless the user chose
      // one in the meantime (see autoSelectFirstEmail).
      autoSelectPending: false
    };
  },
  created() {
    // Which request for the message opened in the wide layout is current (see
    // openEmailDetailContent). Not reactive: nothing renders from it.
    this.emailRequest = 0;
    this.emailRequestHoldsLoading = false;
    // Leaving the opened message for the "select an email" placeholder — a delete, an
    // archive, a move, a spam report, a restore, the message dropping out of the list —
    // drops the request still reading it, whichever handler did it: its answer would
    // otherwise put the removed message straight back on screen. Synchronous, so no
    // answer can land between the switch and the drop.
    this.$watch('selectEmailPlaceHolder', placeholder => {
      if (placeholder) {
        this.supersedeEmailRequest();
      }
    }, { sync: true });
    // "Retry" on a message whose full copy could not be read, in the wide reader.
    this.onRetryEmailRead = (email) => {
      if (this.emailBoxDrawer && !this.$root.isDetailDrawerActive && this.email?.unavailable
          && email?.mailRemoteId === this.email.mailRemoteId) {
        // In the message's own folder: a search result's may not be the listed one, which
        // may hold another message under the same number (EXO-90416).
        this.openEmailDetailContent(email.mailRemoteId, this.email.folder || 'INBOX');
      }
    };
    this.$root.$on('retry-email-read', this.onRetryEmailRead);
    this.isRefreshing = false;
    // Whether a folder switch's list is still on its way, and which switch: the list on
    // screen is then the previous folder's (see openFirstAfterNavigation). Plain: nothing
    // renders them.
    this.folderLoading = false;
    this.folderLoads = 0;
    // The folders drawer's re-read in flight, and whether another is owed (see
    // onFoldersChanged). Plain: nothing renders them.
    this.foldersReload = null;
    this.foldersReloadAgain = false;
    this.foldersReloadInboxOnFailure = false;
    // Plain instance field: a pending timeout id needs no reactivity.
    this.searchDebounceTimer = null;
    // Which hit openSearchResult is opening, so a repeat of it is ignored while another
    // hit takes over. Plain: nothing renders it.
    this.searchOpeningKey = null;
    // Favorites the user toggled here, keyed by folder and UID (favoriteKey), each
    // tagged with the search generation that was current when the mail server
    // acknowledged the \Flagged push, so a search answer that left before that
    // acknowledgement cannot roll the star back. A plain field,
    // not data(): Vue 2 does not observe a Map, and nothing renders it directly —
    // withLocalFavorites() is its only reader, and it runs when a search answer lands.
    this.favoriteOverrides = new Map();
    // Plain instance field guarding the async subcategory expansion against
    // out-of-order answers: only the latest toggle's expansion may land.
    this.categoryExpansionToken = 0;
    // The add-on's own categories (Important / Invitation / Notification, each
    // {id, name, nameId, icon}). All of them are views in the ⋮ menu; Important
    // additionally gets a shortcut chip above the list. The promise is kept so
    // open() can await the categories before trusting the "open on Important"
    // default.
    this.emailCategoryIdsPromise = this.$emailConnectorMailBoxService.getAvailableEmailCategories()
      .then(list => this.emailCategories = list || []);
    // Read the "Default view" setting from here rather than from open(), for the
    // same reason the categories are read from here: both are needed to know
    // WHICH list to show, and asking for them only once the drawer is opening is
    // what made the mailbox render the whole inbox and then narrow it to
    // Important in front of the user. Started at creation, they are settled long
    // before the first click, so open() awaits nothing in practice.
    this.readDefaultCategoryView();
    // The setting is cached, so it has to be re-read when it changes -- otherwise
    // switching the toggle in the user settings would only take effect on the
    // next page load.
    this.onRefreshUserEmailSetting = () => this.readDefaultCategoryView();
    document.addEventListener('refresh-user-email-setting', this.onRefreshUserEmailSetting);
    // The global Favorites drawer clears a mail's flag from outside this app, in
    // its own Vue root: without this door the star it took back would stay lit in
    // a mailbox left open beside it until the next poll. The value it carries is
    // already the server's, so it is applied as acknowledged, never as a pending
    // push to roll back.
    this.onFavoriteStatusChangedOutside = event => {
      const mailRemoteIds = event?.detail?.mailRemoteIds;
      if (mailRemoteIds?.length) {
        this.$root.$emit('apply-email-favorite-status', !!event.detail.favorite, mailRemoteIds, event.detail.folder || 'INBOX', true);
      }
    };
    document.addEventListener('email-favorite-status-changed', this.onFavoriteStatusChangedOutside);
    // A suggestion decided in EVA's Alerts or in a conversation: the rows' markers, the
    // Suggestions view and its count follow (EXO-98147). A closed mailbox reads them too,
    // since the next opening may reuse a read up to a minute old; one never opened
    // doesn't, since its first opening reads them.
    this.stopListeningToDecisions = onDecidedOutsideMailbox(refreshKnownWaitingSuggestions);
    this.$root.$on('switch-folder', this.onSwitchFolder);
    // A share accepted, declined or left from the settings' drawer, opened over the
    // mailbox by the switcher's "Manage shared mailboxes": the switcher follows, and a
    // mailbox left while the user was in it gives way to their own.
    this.onDelegationsUpdated = () => this.refreshSharedMailboxes();
    this.$root.$on('email-delegations-updated', this.onDelegationsUpdated);
    this.$root.$on('open-category-view', this.openCategoryView);
    // The narrow 3-dots menu opened on its categories: their counts need the
    // subcategories, as the column's do (EXO-90881).
    this.$root.$on(CATEGORY_COUNTS_NEEDED_EVENT, this.ensureCategorySubtrees);
    this.$root.$on('enter-select-mode', this.onEnterSelectMode);
    this.$root.$on('update-email-favorite-status', this.onUpdateEmailFavoriteStatus);
    this.$root.$on('apply-email-favorite-status', this.applyEmailsFavoriteStatus);
    this.onRefreshEmailBox = () => {
      if (!this.emailBoxDrawer) {
        return;
      }
      this.loadEmailBox();
    };
    // A message was just sent. Its copy in Sent is written by the mail server, and the
    // add-on re-reads that folder in the background a second or two later — so the ONE
    // reload the send triggers is always too early to show it, and a user standing in
    // their Sent folder would watch nothing happen. Re-arming the watch below is what
    // makes the list re-read itself for the next minute, until the copy lands.
    //
    // Re-arming rather than starting a second timer, and that is deliberate: the drawer
    // already polls itself after a load (that is how categories appear), and a parallel
    // timer with its own stop condition would give the two of them one interval to fight
    // over. Clearing the deadline makes the reload below open a fresh watch instead of
    // counting towards the end of the one already running — which, landing on the last
    // quiet poll of a watch about to expire, would otherwise stop the polling at exactly
    // the moment the sent copy needed it.
    this.onEmailSent = () => {
      this.categoryWatchDeadline = null;
      this.stableCategoryPolls = 0;
    };
    this.$root.$on('email-sent', this.onEmailSent);
    // Every event below that names messages by IMAP UID may say which folder they are
    // numbered in, as its last argument. The reader, a search result and the list rows
    // of a search say it: a UID only numbers a message within its folder, and a search
    // holds several folders, so the listed folder may hold ANOTHER message under the
    // same number -- which a bare UID used to reach on the mail server (EXO-90416).
    this.onOpenEmailDetailContent = (mailRemoteId, folder) => {
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return; 
      }
      this.openEmailDetailContent(mailRemoteId, folder);
    };
    this.onUpdateEmailReadStatus = (read, emails, folder, knownRead, options) => {
      this.updateEmailsReadStatus(read, emails, folder, knownRead, options);
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return; 
      }
      this.selectEmailPlaceHolder = this.placeholderAfterReadStatus(read, emails);
      if (this.selectMode) {
        this.cancelSelectMode();
      }
    };
    // Taking mail out of a shared mailbox is confirmed first, once per session per
    // mailbox (plan 7.6); in the user's own mailbox whenSharedMailboxConfirmed runs the
    // action at once and nothing changes.
    this.onDeleteEmail = (emails, folder) => this.whenSharedMailboxConfirmed(folder, 'delete',
      () => this.applyListAction(emails, () => this.deleteEmails(emails, folder), folder), emails);
    this.onArchiveEmail = (emails, folder) => this.whenSharedMailboxConfirmed(folder, 'archive',
      () => this.applyListAction(emails, () => this.archiveEmails(emails, folder), folder), emails);
    // The two Trash actions, wired exactly as delete and archive are: the rows leave
    // the listing, the reader stops showing what is no longer there, and a running
    // selection ends. The confirmation for the permanent one is asked before the event
    // is emitted, where the user clicked — by the time it arrives here the answer is in.
    this.onRestoreEmail = (emails) => this.applyListAction(emails, () => this.restoreEmails(emails));
    this.onPurgeEmail = (emails) => this.applyListAction(emails, () => this.purgeEmails(emails));
    // Discard, the Drafts folder's own destructive action (EXO-90438), wired like the
    // permanent delete: the confirmation is asked before the event is emitted, where
    // the user clicked, so by the time it arrives here the answer is in.
    //
    // NOT through applyListAction, which the mail actions above share: everything that
    // helper does afterwards -- the placeholder (canDisplaySelectEmailPlaceHolder) and
    // the next row to open (openNextAfterRemoval) -- reads its argument as a list of
    // IMAP UIDs, and what a discard carries is a list of LOCAL draft ids. Handing them
    // over would have the drawer look for messages at those numbers. There is nothing
    // to lose by staying out: a draft has no reader to close -- clicking one opens the
    // composer -- so there is nothing on the right left showing something that is gone.
    this.onDiscardDrafts = (draftLocalIds) => {
      this.discardDrafts(draftLocalIds);
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return;
      }
      if (this.selectMode) {
        this.cancelSelectMode();
      }
    };
    this.$root.$on('restore-email', this.onRestoreEmail);
    this.$root.$on('purge-email', this.onPurgeEmail);
    this.$root.$on('discard-drafts', this.onDiscardDrafts);
    // The two Junk actions, wired the same way. "Mark as spam" leaves from any
    // writable folder, "Not spam" from the Spam listing; a Delete out of Spam is the
    // ordinary delete-email above, addressed to the row's own folder.
    this.onJunkEmail = (emails, folder) => this.whenSharedMailboxConfirmed(folder, 'junk',
      () => this.applyListAction(emails, () => this.markAsJunk(emails, folder), folder), emails);
    this.onNotJunkEmail = (emails) => this.applyListAction(emails, () => this.restoreFromJunk(emails));
    this.$root.$on('junk-email', this.onJunkEmail);
    this.$root.$on('not-junk-email', this.onNotJunkEmail);
    // "Move to..." into one of the user's own folders, wired the same way as archive:
    // the rows leave the listing at once, the reader stops showing what is no longer
    // there, and a running selection ends. The target comes from the picker drawer.
    this.onMoveEmail = (emails, target, folder) => this.whenSharedMailboxConfirmed(folder, 'move',
      () => this.applyListAction(emails, () => this.moveEmails(emails, target, folder), folder));
    this.$root.$on('move-email', this.onMoveEmail);
    // A draft was saved to (or discarded from) the Drafts folder. The list is a
    // mirror of the local cache and the composer has just changed it, so it has to
    // be re-read — this is the only writer outside the sync.
    this.$root.$on('refresh-email-box', this.onRefreshEmailBox);
    this.$root.$on('open-email-detail-content', this.onOpenEmailDetailContent);
    this.$root.$on('update-email-read-status', this.onUpdateEmailReadStatus);
    this.$root.$on('delete-email', this.onDeleteEmail);
    this.$root.$on('archive-email', this.onArchiveEmail);
    this.$root.$on('email-categories-updated', this.onCategoriesUpdated);
    this.$root.$on('open-email-detail-drawer', () => {
      this.supersedeEmailRequest();
      this.email = null;
      // The row the mail drawer is opened from, to give the focus back to once it
      // closes: it takes the focus as it opens, and the arrow keys would otherwise
      // keep reaching a closed drawer (EXO-90414).
      // Its place too: the mail is often deleted or archived from that drawer, and
      // then the row that took its place is the one to come back to.
      const threadKey = document.activeElement?.closest?.('[data-thread-key]')?.getAttribute('data-thread-key');
      this.rowToRefocus = threadKey
        ? { threadKey, index: threadRows(this.emails).findIndex(thread => String(thread.threadId) === threadKey) }
        : null;
    });
    this.onEmailDetailDrawerClosed = () => {
      const row = this.rowToRefocus;
      this.rowToRefocus = null;
      if (!row || !this.emailBoxDrawer || this.expanded) {
        return;
      }
      const threads = threadRows(this.emails);
      const listed = threads.find(thread => String(thread.threadId) === row.threadKey)
        || (row.index >= 0 && threads[Math.min(row.index, threads.length - 1)]);
      if (listed) {
        this.revealThreadRow(listed.threadId);
      }
    };
    this.$root.$on('email-detail-drawer-closed', this.onEmailDetailDrawerClosed);
    // The reader opened on a row it was handed rather than on a UID — a draft's
    // conversation. Same consequence here: this drawer is no longer the one showing a
    // message.
    this.$root.$on('open-email-thread-drawer', () => {
      this.supersedeEmailRequest();
      this.email = null;
    });
    // A draft's conversation opened from the full-screen list: the reader opens on the
    // draft's own row, which the list already holds in full (see the list item's
    // openDraft). The mail drawer answered this when it had a full screen of its own;
    // since there is one full-screen layout, this one does (EXO-90415).
    this.onOpenEmailThreadContent = (email) => {
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive || !this.expanded) {
        return;
      }
      this.showHandedOverEmail(email);
    };
    this.$root.$on('open-email-thread-content', this.onOpenEmailThreadContent);
    this.$root.$on('scheduled-email-updated', this.onScheduledEmailUpdated);
    // A row of the Suggestions view (EXO-90851): a mail of any folder, opened as a mail
    // picked outside the list is.
    this.onOpenSuggestedEmail = opening => {
      if (this.emailBoxDrawer) {
        this.openSuggestedEmail(opening);
      }
    };
    this.$root.$on('open-suggested-email', this.onOpenSuggestedEmail);
    // The mail drawer's expand button: the one full-screen layout is this drawer's, so
    // expanding a mail opened over the list hands the mail over and expands HERE, with
    // that mail open -- the mail drawer then closes itself (EXO-90415).
    this.$root.$on('expand-mail-box-on-email', this.onExpandMailBoxOnEmail);
    // The settings' folders drawer, opened over the mailbox from the folder column
    // (EXO-90415): a folder created, renamed, deleted or opted in or out there -- and
    // the drawer closing -- re-reads the folder list the column and the menu show.
    FOLDERS_CHANGED_EVENTS.forEach(event => this.$root.$on(event, this.onFoldersChanged));
    // The unread badge moved on the server -- new mail synchronized, above all: the one
    // push that reaches an open mailbox, whatever its layout (EXO-90628).
    document.addEventListener(BADGE_UPDATED_EVENT, this.onUnreadBadgeUpdated);
    // A sender's brand logo found, or rows found to pass DMARC, after the page drew
    // them (EXO-90909): pushed on the same channel, the avatars switch in place.
    document.addEventListener(SENDER_LOGO_FOUND_EVENT, this.onSenderLogoFound);
    document.addEventListener(SENDER_ROWS_VERIFIED_EVENT, this.onSenderRowsVerified);
    // The push travels on app-center's badge channel, which only a mounted App Center
    // badge subscribes a page to -- none on the detached tab, none on a site page whose
    // topbar carries no badge: subscribed here, on every page. Social's WebSocket.js
    // keeps one subscription per channel and page, whoever asks first, so a page a badge
    // already subscribed pays nothing.
    this.$socialWebSocket?.initCometd?.(APP_CENTER_BADGE_CHANNEL);
    // Opening the mailbox, optionally straight onto one message — that is how the
    // global Favorites drawer hands a mail over. The payload used to be the plain
    // "loading" flag and callers still pass it that way, so an object is what marks
    // the richer form: passing one where a flag is expected would read as truthy
    // and wrongly show the drawer as synchronizing.
    this.$root.$on('open-mail-box-drawer', async (payload) => {
      const options = payload && typeof payload === 'object' ? payload : {loading: payload};
      // Opening the mailbox, on a message, on a search, or on nothing in particular.
      // The payload used to be the plain "loading" flag and callers still pass it
      // that way, so an object is what marks the richer form: passing one where a
      // flag is expected would read as truthy and wrongly show the drawer as
      // synchronizing.
      if (options.mailRemoteId && options.mailbox) {
        // A message of a mailbox shared with the user, from the platform's search
        // (EXO-90554): the drawer opens on that mailbox first, as the switcher would, so
        // the message reads with its band and its controls -- and not at all when the
        // share is gone meanwhile, which the opening says.
        await this.openSharedMailFromOutside(options);
        return;
      }
      if (options.mailRemoteId) {
        // One message asked for by name -- from the platform's search, or from the
        // Favorites drawer -- opens the reader on its own. Opening the mailbox behind
        // it would leave the user standing in a folder they never asked for the
        // moment they close the message, instead of back where they were looking.
        await this.openMailFromOutside(options);
        return;
      }
      await this.open(options.loading, options.folder, options.mailbox);
      // A search from the platform's search, or from the page address (EXO-90838).
      this.applyOpeningSearch(options);
    });
    this.$root.$on('attachment-download-started', (payload) => {
      this.activeDownload = payload;
    });
    this.$root.$on('attachment-download-finished', () => {
      this.activeDownload = null;
    });
    this.$root.$on('select-email', ({ emailId, draftLocalId, folder, selected }) => {
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return;
      }
      this.selectMode = true;
      // Kept by folder and by the id the message is named by there (EXO-90416,
      // EXO-90438): in a list of search results one UID may be two messages and ticking
      // one must not tick the other, and an unsent draft has no UID to be named by at
      // all -- keyed by that absent number, every one of them was the same row. The
      // event names the message; the key is built here, in the one place that builds one.
      const key = selectionKey({ mailRemoteId: emailId, draftLocalId, folder });
      if (selected) {
        if (!this.selectedEmails.includes(key)) {
          this.selectedEmails.push(key);
        }
      }
      else {
        this.setSelectedEmails(this.selectedEmails.filter(selected => selected !== key));
      }
    });
    this.$root.$on('synchronize-in-progress', () => {
      this.syncInProgress = true;
      this.startAutoRefresh();
    });
  },
  beforeDestroy() {
    // The 2-second refresh interval has three owners (a running sync, the category watch,
    // the remembered-rows watch); none of them may outlive the component.
    this.stopAutoRefresh();
    this.$root.$off('retry-email-read', this.onRetryEmailRead);
    document.removeEventListener('refresh-user-email-setting', this.onRefreshUserEmailSetting);
    document.removeEventListener('email-favorite-status-changed', this.onFavoriteStatusChangedOutside);
    this.stopListeningToDecisions();
    this.$root.$off('refresh-email-box', this.onRefreshEmailBox);
    this.$root.$off('email-sent', this.onEmailSent);
    this.$root.$off('email-detail-drawer-closed', this.onEmailDetailDrawerClosed);
    this.$root.$off('open-email-detail-content', this.onOpenEmailDetailContent);
    this.$root.$off('update-email-read-status', this.onUpdateEmailReadStatus);
    this.$root.$off('delete-email', this.onDeleteEmail);
    this.$root.$off('archive-email', this.onArchiveEmail);
    this.$root.$off('restore-email', this.onRestoreEmail);
    this.$root.$off('purge-email', this.onPurgeEmail);
    this.$root.$off('discard-drafts', this.onDiscardDrafts);
    this.$root.$off('junk-email', this.onJunkEmail);
    this.$root.$off('not-junk-email', this.onNotJunkEmail);
    this.$root.$off('move-email', this.onMoveEmail);
    this.$root.$off('email-categories-updated', this.onCategoriesUpdated);
    this.$root.$off('switch-folder', this.onSwitchFolder);
    this.$root.$off('email-delegations-updated', this.onDelegationsUpdated);
    this.$root.$off('open-category-view', this.openCategoryView);
    this.$root.$off(CATEGORY_COUNTS_NEEDED_EVENT, this.ensureCategorySubtrees);
    this.$root.$off('enter-select-mode', this.onEnterSelectMode);
    this.$root.$off('update-email-favorite-status', this.onUpdateEmailFavoriteStatus);
    this.$root.$off('apply-email-favorite-status', this.applyEmailsFavoriteStatus);
    this.$root.$off('open-email-thread-content', this.onOpenEmailThreadContent);
    this.$root.$off('scheduled-email-updated', this.onScheduledEmailUpdated);
    this.$root.$off('open-suggested-email', this.onOpenSuggestedEmail);
    this.$root.$off('expand-mail-box-on-email', this.onExpandMailBoxOnEmail);
    FOLDERS_CHANGED_EVENTS.forEach(event => this.$root.$off(event, this.onFoldersChanged));
    document.removeEventListener(BADGE_UPDATED_EVENT, this.onUnreadBadgeUpdated);
    document.removeEventListener(SENDER_LOGO_FOUND_EVENT, this.onSenderLogoFound);
    document.removeEventListener(SENDER_ROWS_VERIFIED_EVENT, this.onSenderRowsVerified);
  },
  computed: {
    hasEmails() {
      return this.emails?.length > 0;
    },
    /**
     * The folders as the server lists them: the built-ins this mailbox HAS -- discovered,
     * whether or not they currently hold cached mail, so a Spam folder is offered the way
     * Gmail offers it rather than appearing only once something was filtered -- plus every
     * custom folder with its opt-in. Data, not a hard-coded array: the server's
     * MailFolder.isBrowsable is the one spelling of what may be listed, and this is its
     * answer, so the menu can never offer a folder the backend refuses. In the user's own
     * mailbox the Suggestions view is the one entry added here, right after the Scheduled
     * view, while a suggestion waits (withSuggestionsView, EXO-90851).
     *
     * @returns {Array} the folder descriptors ({key, type, displayName, path, syncEnabled, missing, count})
     */
    folders() {
      // In a shared mailbox, its folders and nothing of the user's own: its INBOX, then the
      // owner's folders the share lets the user see -- Sent, Archive, Trash, Spam and the
      // rest, roles first as the server orders them (EXO-90548). That is the whole column,
      // the whole menu and the whole move-to list: no folder of the user's to file into.
      // A folder listed without the right to read it is left out rather than offered
      // empty -- unless a folder the user may read is inside it: then it stays, as the
      // label its folders nest under, never listed (EXO-90839).
      if (this.currentSharedMailbox) {
        const shared = this.currentSharedMailbox.folders || [];
        return [{
          key: this.currentSharedMailbox.folderKey,
          type: SHARED_INBOX_TYPE,
          syncEnabled: true,
          unreadCount: this.currentSharedMailbox.unreadCount || 0,
        }].concat(shared
          .filter(folder => folder.readable || holdsReadableFolder(folder, shared))
          .map(sharedFolderView));
      }
      return withSuggestionsView(this.emailBox?.folders || [{ key: 'INBOX', type: 'BUILT_IN', syncEnabled: true }],
        waitingSuggestionTotal(), isSuggestionsView(this.currentFolder));
    },
    /**
     * Every folder of the mailbox listed, offered or not: the user's own, or in a shared
     * mailbox all of its owner's -- what decides whether INBOX is the namespace they live
     * under, so a path reads the same on every screen (EXO-90839).
     *
     * @returns {Array} the folder descriptors
     */
    namespaceFolders() {
      if (this.currentSharedMailbox) {
        return (this.currentSharedMailbox.folders || []).map(sharedFolderView);
      }
      return this.folders;
    },
    /**
     * The shared mailbox the drawer is in, or null in the user's own (plan 7.3).
     *
     * @returns {Object} the switcher entry, or null
     */
    currentSharedMailbox() {
      return sharedMailboxState().current;
    },
    /**
     * The folders offered in the 3-dots menu: every built-in the server listed, and the
     * custom folders the user opted in that the mailbox still has.
     *
     * @returns {Array} the folder descriptors to offer
     */
    availableFolders() {
      return this.folders.filter(folder => folder.type !== 'CUSTOM' || (folder.syncEnabled && !folder.missing));
    },
    /**
     * The listed folder's descriptor, for its name and its window.
     *
     * @returns {Object} the descriptor, or a bare built-in one when the list has not loaded
     */
    currentFolderView() {
      return this.folders.find(folder => folder.key === this.currentFolder)
        || { key: this.currentFolder, type: this.currentFolder.startsWith('CUSTOM:') ? 'CUSTOM' : 'BUILT_IN' };
    },
    /**
     * The mirror window of the listed folder when it is one of the user's own, for the
     * "showing the N most recent" line under the list; nothing for a built-in.
     *
     * @returns {Number} the window, or 0
     */
    customFolderWindow() {
      return this.currentFolderView.type === 'CUSTOM' && this.currentFolderView.windowSize || 0;
    },
    syncBlocked() {
      return this.emailBox?.emailSyncStatus === 'BLOCKED';
    },
    title() {
      const title = this.$t('emailConnector.mailBox.list.drawer.title');
      return this.titleSuffix ? `${title} · ${this.titleSuffix}` : title;
    },
    indeterminate() {
      return this.selectedEmails.length > 0 && this.selectedEmails.length < this.emails.length; 
    },
    /**
     * What the title says after the mailbox's name: the folder, the favorite view and
     * the category view the list is narrowed to, each after a dot. Nothing for the
     * inbox, the user's own or a shared mailbox's.
     *
     * @returns {String} the suffix, empty for none
     */
    titleSuffix() {
      const parts = [];
      // Any folder but an inbox names itself, built-in or the user's own, through the
      // one labelling function: a custom name is shown as written.
      if (this.currentFolder !== 'INBOX' && this.currentFolder !== this.currentSharedMailbox?.folderKey) {
        parts.push(this.$emailConnectorMailBoxService.folderLabel(this.currentFolderView, this.$t.bind(this)));
      }
      // The favorite view reads as one more folder-like narrowing of the list.
      if (this.favoriteOnly) {
        parts.push(this.$t('emailConnector.mailBox.list.drawer.folder.favorites'));
      }
      // A category view is a view like a folder, and titles like one.
      if (this.categoryView) {
        parts.push(this.categoryView.name);
      }
      return parts.join(' · ');
    },
    /**
     * Whether the full-screen left pane -- folder column and list -- is on screen: in
     * full screen, whatever the list holds (EXO-90415). An empty folder used to hide it,
     * and with it the only way out of that folder now that the folders are in the
     * column rather than in the menu. Not on a mailbox blocked from synchronizing,
     * where the whole drawer says so.
     *
     * @returns {Boolean} true when the left pane shows
     */
    hasFullAppLeft() {
      return this.expanded && !this.syncBlocked;
    },
    /**
     * The drawer's width: the list's in the narrow layout; in full screen, the left
     * pane's -- the folder column and the list side by side (EXO-90415), as wide as the
     * user dragged them (EXO-90575). Follows exo-drawer's expand flag at once
     * (layoutExpanded).
     *
     * @returns {String} the width, in CSS pixels
     */
    drawerWidth() {
      if (!this.layoutExpanded) {
        return `${LIST_WIDTH_PX}px`;
      }
      return `${this.shownColumnWidths.navigation + this.shownColumnWidths.list}px`;
    },
    /**
     * The folder column's own width, open (as dragged, EXO-90575) or as a rail.
     *
     * @returns {String} the width, in CSS pixels
     */
    navigationWidth() {
      return `${this.shownColumnWidths.navigation}px`;
    },
    /**
     * The count each folder of the column shows (EXO-90415): the unread mail of the
     * inbox (the plain inbox, whatever the badge counts) and of the spam, moved by the
     * reads made here since the list was loaded; every message of the drafts.
     *
     * @returns {Object} {count, unread} by folder key
     */
    folderCounts() {
      const counts = {};
      this.folders.forEach(folder => {
        // A shared mailbox's INBOX is counted like the user's own, where the rights keep
        // read state (s): without it the count is one nothing the user does can move.
        if (UNREAD_COUNTED_FOLDERS.includes(folder.key)
            || (folder.type === SHARED_INBOX_TYPE
                && canMarkReadIn(folder.key))) {
          counts[folder.key] = {
            count: Math.max(0, (folder.unreadCount || 0) + (this.unreadAdjustments[folder.key] || 0)),
            unread: true,
          };
        } else if (TOTAL_COUNTED_FOLDERS.includes(folder.key)) {
          // The Scheduled view says when one of its mails needs the user: not sent, or
          // not confirmed sent (EXO-90434).
          counts[folder.key] = folder.attention
            ? { count: folder.count || 0, unread: false, attention: true }
            : { count: folder.count || 0, unread: false };
        }
      });
      return counts;
    },
    /**
     * The unread mail of each category over the loaded window of the listed folder
     * (EXO-90415): the categories are assigned to cached mail, so this is what the
     * client holds -- the same window a category view lists.
     *
     * @returns {Object} the count by category id
     */
    categoryUnreadCounts() {
      const unread = (this.emailBox?.emails || []).filter(email => !email.read && !this.isOptimisticallyRemoved(email));
      return Object.fromEntries(this.emailCategories.map(category => {
        const ids = this.categorySubtrees[category.id] || [category.id];
        return [category.id, unread.filter(email => (email.categoryIds || []).some(id => ids.includes(id))).length];
      }));
    },
    /**
     * What the column's toggle does, for its tooltip and its accessible name.
     *
     * @returns {String} the label
     */
    navigationToggleLabel() {
      return this.$t(this.navigationRail
        ? 'emailConnector.mailBox.list.drawer.navigation.expand'
        : 'emailConnector.mailBox.list.drawer.navigation.collapse');
    },
    // The Important category, which gets a shortcut chip above the list on top
    // of its ⋮ menu entry; null until categories load (or when the default
    // categories are not seeded) — the chip simply doesn't show then.
    importantCategory() {
      return this.emailCategories.find(category => category.nameId === 'emailImportantCategory') || null;
    },
    // The category the list is switched to, or null outside any category view.
    categoryView() {
      return this.emailCategories.find(category => category.id === this.categoryViewId) || null;
    },
    /**
     * Whether a chip or a category view narrows the list: the full-screen empty list
     * then says so, and offers to clear them (EXO-90415).
     *
     * @returns {Boolean} true when a filter is on
     */
    hasActiveFilters() {
      return this.favoriteOnly || this.unreadOnly || !!this.categoryViewId;
    },
    /**
     * Whether the search row offers its search and advanced search buttons (EXO-90838).
     * Off in select mode, which owns the row's place, and where there is nothing to
     * search (isFolderSearchable). In a shared mailbox it searches that mailbox's copy
     * of the folder shown (EXO-90590).
     *
     * @returns {Boolean} true when the search box is offered
     */
    canSearch() {
      return !this.syncBlocked && !this.selectMode && this.isFolderSearchable(this.currentFolder);
    },
    /**
     * Whether the Scheduled view is listed (EXO-90434): its own list replaces the
     * folder's, with no chips, search, selection or drag.
     *
     * @returns {Boolean} true on the Scheduled view
     */
    scheduledView() {
      return isScheduledView(this.currentFolder);
    },
    /**
     * Whether the Suggestions view is listed (EXO-90851): its own list replaces the
     * folder's, as the Scheduled view's does, narrowed by the Favorites and Unread chips
     * as a folder's list is (EXO-90892); its rows are the folder list's, selected and
     * dragged as they are there (EXO-90871).
     *
     * @returns {Boolean} true on the Suggestions view
     */
    suggestionsView() {
      return isSuggestionsView(this.currentFolder);
    },
    /**
     * What the Scheduled view's list watches to re-read itself: the view's count and
     * warning as the last folder listing gave them, which move when the dispatcher sends
     * a mail or one fails.
     *
     * @returns {String} the signal
     */
    scheduledViewSignal() {
      const view = this.folders.find(folder => isScheduledView(folder.key));
      return view ? `${view.count || 0}|${!!view.attention}` : '0|false';
    },
    /**
     * Whether a search is shown in place of the folder's list: the search box's text, or
     * the advanced search's criteria (EXO-90838).
     *
     * @returns {Boolean} true while a search is shown
     */
    searchActive() {
      return !!this.searchTerm || this.advancedSearchActive;
    },
    /**
     * Instant matches from the emails the app already holds (the whole cached window of
     * the current folder), drawn before any answer: the search box's text over the
     * subject and the sender, as the server searches it, and the advanced criteria as
     * listedRowMatches can tell them from a listed row (EXO-90838) -- never more than
     * the copy's own search finds. None for another folder than the one listed, nor
     * under a range of days.
     *
     * @returns {Array} the instant hits
     */
    localSearchMatches() {
      const term = this.searchTerm.toLowerCase();
      if (!this.searchActive || this.searchFolder !== this.currentFolder) {
        return [];
      }
      return (this.emailBox?.emails || [])
        .filter(e => listedRowMatches(e, term, this.searchCriteria) === true)
        .map(e => ({
          mailRemoteId: e.mailRemoteId,
          folder: e.folder || this.currentFolder,
          subject: e.subject,
          sender: e.sender,
          receivedDate: e.receivedDate,
          read: e.read,
          // The server reports the flag on its own hits, and merges last, so a
          // favorite set from another mail client wins over this cached copy.
          starred: e.starred,
          cached: true,
          // Kept because the rows double as the reader's list, whose category
          // filter dereferences categoryIds on every row.
          categoryIds: e.categoryIds || [],
          // What the row shows beside the envelope, as the answers' hits carry it
          // (EXO-90882): the excerpt and attachments, the conversation's size and draft.
          content: e.content,
          threadCount: e.threadCount,
          threadHasDraft: e.threadHasDraft,
        }));
    },
    /**
     * Local matches shown instantly, the copy's and the server's hits MERGED in when they
     * land -- never replacing: the server returns only the newest matches, so with many
     * hits a result the user is already reading could vanish under a replacement. Keyed
     * on (folder, uid), the copy's fields over the listed row's (EXO-90838), the server's
     * over both.
     *
     * @returns {Array} the search's hits, newest first
     */
    mergedSearchResults() {
      const merged = new Map();
      this.localSearchMatches.forEach(result => merged.set(`${result.folder}:${result.mailRemoteId}`, result));
      this.searchLocalResults.forEach(result => {
        const key = `${result.folder}:${result.mailRemoteId}`;
        merged.set(key, { categoryIds: [], ...merged.get(key), ...result });
      });
      this.searchServerResults.forEach(result => {
        const key = `${result.folder}:${result.mailRemoteId}`;
        // Server hits carry no categoryIds; default them for the reader's list.
        merged.set(key, { categoryIds: [], ...merged.get(key), ...result });
      });
      return Array.from(merged.values())
        .filter(result => !this.isOptimisticallyRemoved(result))
        .filter(result => this.searchResultMatchesFilters(result))
        .sort((first, second) => new Date(second.receivedDate) - new Date(first.receivedDate));
    },
    canGoBack() {
      return this.selectMode && !this.expanded;
    },
    /**
     * The listed messages, for the arrow keys and for the reader moving on after an
     * action (listNavigationMixin): the search's hits, the Suggestions view's mails
     * (EXO-90875), the folder's rows otherwise -- the list on screen. A mail of the
     * Suggestions view is opened pinned (openMailFromOutside), so the reader does not
     * move on after an action there: it shows the placeholder.
     *
     * @returns {Array} the listed messages
     */
    navigationEmails() {
      return this.listedEmails;
    },
    /**
     * The rows the reader looks the opened mail's conversation up in: the Suggestions
     * view's mails while it is listed (EXO-90875), the folder's rows otherwise. A mail of
     * the Suggestions view is then read as its conversation, by the thread id its row
     * carries, as a row of the folder's list is -- not by the opened copy's own, which
     * can be out of date: the browser may answer the copy from its cache (a 304 on an
     * eTag that does not follow the row), with the thread id and the row id of a row
     * since replaced.
     *
     * @returns {Array} the rows
     */
    readerEmails() {
      return this.suggestionsView ? this.suggestionMails : this.emails;
    },
    /**
     * The rows the list on screen holds, for the bulk actions bar and the selection's
     * placeholder, which read a selected row's folder and kind off them (EXO-90871): a
     * search's hits, the Suggestions view's mails, the folder's rows otherwise -- the
     * three lists select their rows alike, by folder and UID.
     *
     * @returns {Array} the listed rows
     */
    listedEmails() {
      if (this.searchActive) {
        return this.mergedSearchResults;
      }
      return this.suggestionsView ? this.suggestionMails : this.emails;
    },
    /**
     * The Suggestions view's mails (EXO-90851), as last read, less the ones an action
     * here took out of their folder before the server says so (isOptimisticallyRemoved)
     * -- as the folder's list and the search's hits leave theirs out (EXO-90871) --, and
     * narrowed by the Favorites and Unread chips as a folder's list is (matchesListChips,
     * EXO-90892). On the client: the view's read answers every mail it lists at once,
     * bounded by the mailbox's pending cap, so no page is left out of what it narrows.
     * A mail the Favorites chip takes out of the view while the reader shows it stays in
     * the reader, as a search hit does: it was opened pinned (openSuggestedEmail), and
     * leaveUnlistedEmail spares a pinned mail.
     *
     * @returns {Array} the mails, newest first
     */
    suggestionMails() {
      return waitingSuggestionMails().filter(mail => !this.isOptimisticallyRemoved(mail) && this.matchesListChips(mail));
    },
    /**
     * Whether the drawer is open, for listNavigationMixin: the arrow keys are listened
     * to on the whole page only then.
     *
     * @returns {Boolean} true while the mailbox is open
     */
    navigationDrawerOpen() {
      return this.emailBoxDrawer;
    },
    /**
     * The search hit the reader shows, as the search results key it (folder and UID),
     * so its row is lit.
     *
     * @returns {String} the key, or null when the reader shows none
     */
    openedSearchKey() {
      return this.email && !this.selectEmailPlaceHolder ? `${this.email.folder || 'INBOX'}:${this.email.mailRemoteId}` : null;
    },
    /**
     * Whether Up and Down walk the list right now: the drawer is the one on screen (the
     * mail drawer opened over it takes the keys), and not in a multi-selection, whose
     * checkboxes a key must not tick. The search results are walked like the folder's
     * list, one hit per row.
     * <p>
     * Not cached: the mail drawer's flag is a plain property of the root, which Vue does
     * not observe, so a cached value would keep answering from before that drawer
     * opened or closed.
     *
     * @returns {Boolean} true when the arrow keys drive the list
     */
    canNavigateList: {
      cache: false,
      get() {
        return this.emailBoxDrawer && !this.$root.isDetailDrawerActive
          && !this.selectMode && !this.syncBlocked && this.navigationEmails.length > 0;
      },
    },
    /**
     * Everything a pending first-mail opening waits on, in one value to watch: the
     * list's rows, the search's, the Suggestions view's (EXO-90875), and whether any of
     * them is still loading.
     *
     * @returns {String} a value that changes whenever one of them does
     */
    autoSelectSignal() {
      return [this.emails.length, this.mergedSearchResults.length, this.suggestionsView && this.suggestionMails.length,
        this.loading, this.syncInProgress, this.searchServerRunning, this.suggestionsLoading].join('|');
    },
    emails() {
      let emails = this.emailBox?.emails || [];
      // The optimistic removals, by folder as well as UID (see isOptimisticallyRemoved).
      emails = emails.filter(e => !this.isOptimisticallyRemoved(e));
      emails = this.withRefreshPendingRows(emails);
      // The filters combine: each one narrows what the others left, so
      // "unread favorites in this category" is just everything toggled on. A
      // category VIEW is single selection (categoryViewId), so at most one
      // category ever narrows the list; Favorites and Unread apply on top of
      // whichever view is open.
      emails = emails.filter(e => this.matchesListChips(e));
      if (this.selectedCategoryIds.length > 0) {
        emails = emails.filter(e => this.selectedCategoryIds.some(id => e.categoryIds.includes(id)));
      }
      return emails;
    }
  },
  watch: {
    /**
     * The category view changed (opened, replaced or left -- from the folder column,
     * the 3-dots menu or the Important shortcut chip): expands it to its subcategories,
     * which is what rows are matched against, or to the category alone when the
     * expansion fails. The token drops an expansion that finishes after a newer change
     * already superseded it.
     *
     * @param {Number} id the category id, null when the view is left
     * @returns {Promise<void>} resolved once expanded
     */
    async categoryViewId(id) {
      this.cancelSelectMode();
      const token = ++this.categoryExpansionToken;
      // An expansion that fails narrows to the category itself, as the column's counts
      // do (readCategorySubtrees): the view then lists, and opens its first mail.
      const expanded = id ? await Promise.resolve(this.$emailConnectorMailBoxService.getSubcategoryIds(id)).catch(() => [id]) : [];
      if (token === this.categoryExpansionToken) {
        this.selectedCategoryIds = expanded;
        // In full screen a view is navigated to like a folder: when the mail on screen
        // is not in it, its first mail opens (EXO-90415). After the list's own watcher
        // has had its say on whether the mail on screen is still listed.
        await this.$nextTick();
        if (token === this.categoryExpansionToken) {
          this.openFirstAfterNavigation();
        }
      }
    },
    /**
     * The list changed: the reader leaves a mail it no longer lists.
     *
     * @returns {void}
     */
    emails() {
      this.leaveUnlistedEmail();
    },
    /**
     * Opens the first mail a pending full-screen opening was waiting for, as soon as
     * the list (or the search) it waited on changes (see autoSelectFirstEmail).
     *
     * @returns {void}
     */
    autoSelectSignal() {
      if (this.autoSelectPending) {
        this.autoSelectFirstEmail();
      }
    },
    selectEmailPlaceHolder() {
      if (this.selectEmailPlaceHolder) {
        this.$root.$emit('set-opened', null);
      }
    },
    selectMode() {
      if (this.selectMode) {
        this.$root.$emit('set-opened', null);
      }
      else if (!this.selectEmailPlaceHolder) {
        // No open message when select mode was entered from the ⋮ menu in the
        // narrow drawer — nothing to re-highlight then.
        this.$root.$emit('set-opened', this.email?.mailRemoteId || null);
      }
    }
  },
  methods: {
    /**
     * Re-reads the user's "Default view" setting into the cached promise open()
     * awaits. Failing is silent and answers null: an unreadable setting means an
     * unfiltered inbox, never a blocked drawer.
     *
     * @returns {void}
     */
    readDefaultCategoryView() {
      this.defaultCategoryViewPromise = this.$emailConnectorCommonService.getUserEmailSetting()
        .then(setting => {
          this.ownAddress = setting?.emailAddress || '';
          this.managed = !!setting?.managed;
          return setting && setting.defaultCategoryView || null;
        })
        .catch(() => null);
    },
    /**
     * Seeds the view the mailbox opens on, before anything is rendered.
     *
     * When the user settings' "Default view" toggle is on, the stored default
     * holds the Important category's id and the mailbox opens on the Important
     * view — chip lit, menu entry highlighted, title suffixed, one state. When
     * it is off, or when the stored id is not Important's (one left behind by
     * the former category select, say), the inbox opens unfiltered.
     *
     * Awaited BEFORE the first load on purpose. Doing it afterwards showed the
     * user the whole inbox and then narrowed it under them, which read as the
     * mailbox being slow and changing its mind. Both promises are started when
     * the component is created, so by the time anyone opens the drawer there is
     * nothing left to wait for.
     *
     * A filter the user has already touched still wins: the default only seeds.
     *
     * @returns {Promise<void>} resolves once the view is decided
     */
    async applyDefaultCategoryView() {
      const [defaultView] = await Promise.all([this.defaultCategoryViewPromise, this.emailCategoryIdsPromise]);
      if (this.filtersTouched) {
        return;
      }
      this.categoryViewId = defaultView && this.importantCategory && defaultView === this.importantCategory.id
        ? this.importantCategory.id : null;
    },
    async open(loading, folder = null, mailbox = null) {
      if (loading) {
        this.syncInProgress = true;
        await this.$nextTick();
      }
      // The switcher's entries, read on every opening: a share accepted since the last
      // one is offered. Awaited only when the opening names a shared mailbox (the
      // mailbox= deep link, plan 7.4) -- that entry is what the band and
      // the listing need, and it is there before the list is asked for.
      const sharedMailboxes = loadSharedMailboxes();
      const sharedMailbox = mailbox ? sharedMailboxById(mailbox)
        || await sharedMailboxes.then(() => sharedMailboxById(mailbox)) : null;
      setCurrentSharedMailbox(sharedMailbox);
      if (mailbox && !sharedMailbox) {
        // A shortcut to a share left, declined or revoked since: the user's own mailbox,
        // and why (plan 5.2).
        this.alertSharedMailboxGone();
      }
      // Always (re)open on the inbox -- or the built-in folder the caller names, the
      // Scheduled view for the notification of a mail not sent (EXO-90434), or the
      // shared mailbox the deep link names -- without leftover search, filter or view
      // state.
      this.currentFolder = sharedMailbox?.folderKey || (OPENABLE_FOLDERS.includes(folder) ? folder : 'INBOX');
      this.favoriteOnly = false;
      this.unreadOnly = false;
      this.categoryViewId = null;
      this.filtersTouched = false;
      this.clearSearch();
      this.loading = true;
      this.emailBoxDrawer = true;
      // The "open on Important" default is the user's own inbox's: a folder or a shared
      // mailbox asked for by name opens as it is.
      if (this.currentFolder === 'INBOX') {
        await this.applyDefaultCategoryView();
      }
      await this.loadEmailBox();
      this.loading = false;
      if (this.syncInProgress) {
        this.startAutoRefresh();
      }
    },
    /**
     * Opens one listed message in the expanded reader.
     *
     * The folder comes off the clicked ROW. An IMAP UID numbers messages within one
     * folder, and this read is answered from the cache under the folder it is asked
     * for — so letting it default to the inbox, as it did, asked for a message that
     * is not there and the click did nothing at all. It was invisible while the
     * expanded pane only ever listed the inbox; it takes any non-inbox folder to
     * show, and Trash is the third to arrive. Both paths that open a message from
     * OUTSIDE the list (a search hit, a favorite) already pass the folder — this is
     * the same lookup the narrow drawer does in its own folderOf.
     *
     * An automatic opening (options.automatic: the first mail in full screen, the next
     * one after an action, the one the arrow keys stopped on) neither marks the message
     * read nor counts it as opened: listNavigationMixin does both once the user stayed
     * on it (EXO-90414).
     *
     * A mail handed over by the mail drawer (options.handover, EXO-90415) is not read
     * or counted again either: that drawer did both when it opened it.
     *
     * @param {Number} mailRemoteId the message's IMAP UID within the listed folder
     * @param {String} folder the folder it is numbered in, when the row says so
     * @param {Object} options {automatic}: whether the user did not ask for this mail;
     *   {handover}: whether the mail drawer handed it over, already read
     * @returns {Promise} resolved once the message is on screen (nothing for an inert row)
     */
    openEmailDetailContent(mailRemoteId, folder = null, options = {}) {
      // A row an Undo put back, or a move filed here, is a snapshot: it carries the UID
      // it had before the move (or a placeholder, see rememberMovedRows), which the
      // server's re-read replaces, so nothing can be opened by it yet. The row renders
      // inert meanwhile (see the list item), and a click that reaches here all the same
      // is ignored rather than answered with a reader that fails to load.
      if (this.emails.find(e => e.mailRemoteId === mailRemoteId)?.refreshPending) {
        return;
      }
      // Opening from the list is the user choosing again: whatever was pinned open
      // from elsewhere gives way to it, and so does a first mail waiting to open.
      this.pinnedEmail = false;
      this.autoSelectPending = false;
      this.supersedeEmailRequest();
      const request = this.emailRequest;
      // The folder the UID is numbered in: the clicked row's own, which is the only
      // one this read may be answered from -- the listing may hold ANOTHER message
      // under the same number (EXO-90416).
      const ownFolder = this.folderOfEmail(mailRemoteId, folder);
      // The listed row, in that folder, to open the reader on at once: reading the
      // conversation in parallel with this request (see the detail drawer's
      // fetchEmail); only a message the list does not hold hides the content until it
      // answers. Clicking the message already open keeps its full copy on screen
      // meanwhile.
      const listed = this.emails.find(e => e.mailRemoteId === mailRemoteId && (e.folder || 'INBOX') === ownFolder);
      const alreadyOpen = listed && this.email && !this.email.unavailable && !this.$emailConnectorMailBoxService.isListingRow(this.email)
        && this.email.mailRemoteId === listed.mailRemoteId && (this.email.folder || 'INBOX') === (listed.folder || 'INBOX');
      if (listed) {
        if (!alreadyOpen) {
          this.email = listed;
        }
        this.selectEmailPlaceHolder = false;
      } else {
        this.loading = true;
        this.emailRequestHoldsLoading = true;
      }
      this.loadingEmail = true;
      // Read from the moment it is opened, as the detail drawer does: the reader marks
      // the conversation's unread rows read as soon as the conversation lands, which
      // may be before this answer, and it must find this one already read -- in the
      // message's OWN folder (EXO-90416). Not when the user did not ask for it: then it
      // is read once they stayed on it (EXO-90414). Not for a mail handed over by the
      // mail drawer either: that drawer read it, and counted it as opened, when it
      // opened it (EXO-90415).
      const quiet = options.automatic || options.handover;
      if (!quiet) {
        this.updateEmailsReadStatus(true, [mailRemoteId], ownFolder);
        // Opened by the user, so displayed to them: a read receipt its sender asked for
        // may leave on its own (EXO-90435) -- said here for the mail already on screen,
        // which the reader does not load again (a click ending an automatic opening's
        // wait), since a new one counts as displayed when it loads.
        this.$root.$emit('email-read-on-display', { mailRemoteId, folder: ownFolder });
      }
      const read = quiet
        ? this.$emailConnectorMailBoxService.getEmailByRemoteId(mailRemoteId, ownFolder, { broadcast: false })
        : this.$emailConnectorMailBoxService.getEmailByRemoteId(mailRemoteId, ownFolder);
      return read.then((email) => {
        if (request !== this.emailRequest) {
          return;
        }
        this.email = email;
        this.selectEmailPlaceHolder = false;
      }).catch(() => {
        if (request !== this.emailRequest || !listed) {
          return;
        }
        if (this.readerPartial) {
          document.dispatchEvent(new CustomEvent('alert-message', {detail: {
            alertType: 'error',
            alertMessage: this.$t('emailConnector.mailBox.search.openError'),
          }}));
        }
        if (!alreadyOpen && this.email === listed) {
          this.email = this.$emailConnectorMailBoxService.settleListingRow(listed);
        }
      }).finally(() => {
        if (request === this.emailRequest) {
          this.releaseEmailRequest();
        }
      });
    },
    /**
     * Drops whatever request for the wide layout's message is still on its way, so its
     * answer can neither repaint an older message over the one now wanted nor end the
     * loading state of the current one.
     *
     * @returns {void}
     */
    supersedeEmailRequest() {
      this.emailRequest++;
      this.releaseEmailRequest();
      // Whatever opens now is the user's choice or a new automatic opening, which
      // starts its own wait: the previous mail's wait is over (EXO-90414).
      this.cancelAutoOpenDwell();
    },
    /**
     * Ends the loading state the current message request put on.
     *
     * @returns {void}
     */
    releaseEmailRequest() {
      this.loadingEmail = false;
      if (this.emailRequestHoldsLoading) {
        this.emailRequestHoldsLoading = false;
        this.loading = false;
      }
    },
    /**
     * The exo-drawer INSIDE the pinneable-drawer wrapper the emailBoxDrawer ref points
     * at: the one that holds the expand state (expand). The wrapper (EXO-89874) forwards
     * only open, close, startLoading, endLoading and toogleExpand, so reading or
     * setting any of those on the ref itself reaches nothing (EXO-90578: the search
     * from outside never filled the field, the field was never emptied, and a
     * hand-over collapsed a mailbox already expanded).
     * <p>
     * Falls back to the ref itself where it is a plain exo-drawer. Depends on the
     * `ref="drawer"` social's PinneableDrawer.vue puts on its exo-drawer: renamed, the
     * fallback would silently bring the bug back.
     *
     * @returns {Object} the exo-drawer, or undefined before the drawer is rendered
     */
    innerMailDrawer() {
      const drawer = this.$refs.emailBoxDrawer;
      return drawer?.$refs?.drawer || drawer;
    },
    /**
     * Opens the mailbox on a search someone started elsewhere — today, in the
     * platform's unified search, which only looks at the locally held mail.
     *
     * The term is put in the drawer's own filter field rather than searched
     * silently: the user sees what is being searched, can refine it, and lands in
     * the field that reaches the whole mailbox, which is the point of coming here.
     *
     * @param {String} term the text to search for
     * @returns {void}
     */
    openSearchFromOutside(term) {
      this.searchFieldOpen = true;
      this.searchFieldText = term;
      this.runSearch(term);
    },
    /**
     * Opens one message of a mailbox shared with the user picked outside the mailbox --
     * a hit of the platform's unified search (EXO-90554). The drawer is opened on that
     * mailbox first (the mailbox= opening of open), which reads the switcher's entries,
     * so the reader finds the share's rights for the message's folder; a share left,
     * declined or revoked since leaves the user in their own mailbox with the reason,
     * and no message is opened.
     *
     * @param {Object} opening what to open: {mailRemoteId, folder, cached, mailbox}
     * @returns {Promise} resolved once the message is on screen, or the share found gone
     */
    async openSharedMailFromOutside(opening) {
      await this.open(false, null, opening.mailbox);
      if (String(sharedMailboxState().current?.delegationId) !== String(opening.mailbox)) {
        return;
      }
      await this.openMailFromOutside(opening);
    },
    /**
     * Opens one message picked outside the mailbox — from the platform's unified
     * search, or from the global Favorites drawer.
     *
     * Such a message is a search hit in everything but name: it may sit in another
     * folder, and it may not be held locally at all. So an uncached one is pulled in
     * before it is opened, and a mailbox busy synchronizing says "one moment" rather
     * than failing.
     *
     * The reader is handed a list containing the message itself. That is not a
     * detail: the reader works out which folder to read from by looking the id up in
     * the list it was given, and a UID is only unique within its folder. Handed
     * nothing, it assumed the inbox -- and every hit that was not a cached inbox
     * message opened as an empty reader titled "(no subject)".
     *
     * @param {Object} opening what to open: {mailRemoteId, folder, cached}, and the rows
     *   of the list it was picked in (emails), which the mail drawer is handed in its
     *   place -- the Suggestions view's (EXO-90875)
     * @param {Object} options {automatic}: whether the user did not ask for this mail,
     *   which is then not counted as opened (see listNavigationMixin)
     * @returns {Promise} resolved once the message is on screen
     */
    async openMailFromOutside(opening, options = {}) {
      // No folder means the inbox, and anything that does not say otherwise is
      // already cached: that is the Favorites drawer, whose mails are cached rows of
      // any folder, sent with their folder.
      const hit = {
        mailRemoteId: opening.mailRemoteId,
        folder: opening.folder || 'INBOX',
        cached: opening.cached !== false,
      };
      this.pinnedEmail = true;
      this.autoSelectPending = false;
      // One request among the reader's (see openEmailDetailContent): it supersedes any
      // opening still on its way and is superseded by any later one, which also ends
      // the loading state it holds.
      this.supersedeEmailRequest();
      const request = this.emailRequest;
      this.loading = true;
      this.emailRequestHoldsLoading = true;
      try {
        if (!hit.cached) {
          await this.fetchSearchedEmail(hit);
          // Superseded while the message was being pulled in: nothing more to read.
          if (request !== this.emailRequest) {
            return;
          }
        }
        if (this.expanded && this.emailBoxDrawer) {
          const opened = options.automatic
            ? await this.$emailConnectorMailBoxService.getEmailByRemoteId(hit.mailRemoteId, hit.folder, { broadcast: false })
            : await this.$emailConnectorMailBoxService.getEmailByRemoteId(hit.mailRemoteId, hit.folder);
          if (request !== this.emailRequest) {
            return;
          }
          this.email = opened;
          this.selectEmailPlaceHolder = false;
          this.$root.$emit('set-opened', hit.mailRemoteId);
        } else {
          this.$root.$emit('open-email-detail-drawer', hit.mailRemoteId, opening.emails || [hit], this.syncInProgress, this.webmailUrl, true, !this.emailBoxDrawer, hit.folder);
        }
      } catch (error) {
        // An opening superseded meanwhile is not the user's any more: no toast for it.
        if (request === this.emailRequest) {
          this.alertOutsideOpeningFailed(error);
        }
      } finally {
        if (request === this.emailRequest) {
          this.releaseEmailRequest();
        }
      }
    },
    /**
     * Says why a message picked outside the mailbox could not be opened
     * (openMailFromOutside): a mailbox held by a running synchronization is a "one
     * moment", not a failure.
     *
     * @param {Object} error the failure, its status 409 for a running synchronization
     * @returns {void}
     */
    alertOutsideOpeningFailed(error) {
      const syncing = error?.status === 409;
      const messageKey = syncing && 'emailConnector.mailBox.search.syncInProgress'
        || 'emailConnector.mailBox.search.openError';
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: syncing && 'warning' || 'error',
        alertMessage: this.$t(messageKey),
      }}));
    },
    /**
     * Opens a mail of the Suggestions view (EXO-90851) as a mail picked outside the list
     * is (openMailFromOutside), handing the reader the view's rows (EXO-90875): the
     * mail drawer reads its conversation by the thread id its row carries, as the
     * full-screen reader does (readerEmails).
     *
     * @param {Object} mail the view's row, or {mailRemoteId, folder} of one
     * @param {Object} options {automatic}: whether the user did not ask for this mail
     * @returns {Promise} resolved once the message is on screen
     */
    openSuggestedEmail(mail, options = {}) {
      return this.openMailFromOutside({
        mailRemoteId: mail.mailRemoteId,
        folder: mail.folder,
        cached: true,
        emails: this.suggestionMails,
      }, options);
    },
    /**
     * Expands this drawer on the mail the mail drawer was showing -- the mail drawer's
     * expand button (EXO-90415). There is one full-screen layout, this one: expanding a
     * mail opened over the list lands in it with that mail open, and collapsing comes
     * back to the list, as in Gmail. The mail drawer closes itself right after.
     * <p>
     * The mail is put in the reader before the layout switches, so updateExpand finds
     * one open and neither shows the placeholder nor opens the first mail of the list.
     * A search hit lands in the full-screen search results, lit, since the search is
     * still running here; a mail the list does not hold -- one opened from the global
     * Favorites drawer over the mailbox -- is pinned, as openMailFromOutside pins it. No
     * mail at all (its copy could not be read) expands on the list.
     *
     * @param {Object} handover {email, folder}: the mail the mail drawer shows, and the
     *   folder it is numbered in
     * @returns {void}
     */
    onExpandMailBoxOnEmail(handover) {
      if (!this.emailBoxDrawer) {
        return;
      }
      // The mail drawer is closing on a hand-over, not on a return to the list: the row
      // it was opened from is no longer the one to focus.
      this.rowToRefocus = null;
      if (handover?.email) {
        this.showHandedOverEmail(handover.email, handover.folder);
      }
      const drawer = this.innerMailDrawer();
      if (drawer && !drawer.expand) {
        drawer.toogleExpand();
      }
    },
    /**
     * Shows in the reader a mail another surface already holds: the mail drawer's, on
     * a hand-over, or a draft's conversation row the full-screen list was clicked on.
     * <p>
     * A full copy -- or a draft's row, which the reader only needs the thread of -- is
     * shown as it is: nothing to fetch, nothing to read again. A bare list row, or a
     * copy that could not be read, is opened through the ordinary path for its full
     * copy, as already read (options.handover).
     *
     * @param {Object} email the mail to show
     * @param {String} folder the folder it is numbered in, when the caller knows it
     * @returns {void}
     */
    /**
     * Follows the Scheduled view's mail the full-screen reader shows (EXO-90434): its new
     * date or state once the view was read again, or the "select an email" placeholder
     * once it is no longer scheduled -- sent, cancelled, discarded, being edited.
     *
     * @param {String} draftLocalId the mail's draft local id
     * @param {Object} row the reader's row for it now, null when it left the view
     * @returns {void}
     */
    onScheduledEmailUpdated(draftLocalId, row) {
      if (!this.expanded || !this.email?.scheduledRow || this.email.draftLocalId !== draftLocalId) {
        return;
      }
      if (row) {
        this.email = row;
      } else {
        this.pinnedEmail = false;
        this.email = null;
        this.selectEmailPlaceHolder = true;
      }
    },
    showHandedOverEmail(email, folder = null) {
      const ownFolder = folder || email.folder || 'INBOX';
      const listed = this.emails.find(e => e.mailRemoteId === email.mailRemoteId && (e.folder || 'INBOX') === ownFolder);
      this.autoSelectPending = false;
      if (listed && (email.unavailable || this.$emailConnectorMailBoxService.isListingRow(email))) {
        this.$root.$emit('set-opened', email.mailRemoteId);
        this.openEmailDetailContent(email.mailRemoteId, ownFolder, { handover: true });
        return;
      }
      this.supersedeEmailRequest();
      // A search hit stays on screen through the search's own rule (see the emails
      // watcher); anything else the list does not hold is pinned open.
      this.pinnedEmail = !listed && !this.searchActive;
      this.email = email;
      this.selectEmailPlaceHolder = false;
      this.$root.$emit('set-opened', email.mailRemoteId);
    },
    onAbortDownloadConfirmed() {
      this.$root.$emit('abort-download-attachment', this.activeDownload.mailRemoteId, this.activeDownload.attachmentRemoteId, this.activeDownload.abortController);
      this.close();
    },
    /**
     * Whether the wide layout shows the "select an email" placeholder after a read
     * status was applied to some messages.
     * <p>
     * Marking UNREAD is the "mark unread and put it away" intent, and puts away the
     * opened message when it is among them. Marking READ never does: it is what
     * opening a message does to its conversation — the reader marks the unread ones
     * read as soon as the conversation lands, possibly before the opened message's own
     * request has answered — and sending the reader to the placeholder then dropped
     * that request and left the user facing "Select an email" instead of the message
     * they had just clicked. It only shows the placeholder when nothing is open.
     *
     * @param {boolean} read - the read status applied
     * @param {Array<Number>} emails - the messages it was applied to
     * @returns {boolean} whether to show the placeholder
     */
    placeholderAfterReadStatus(read, emails) {
      if (read) {
        return this.selectEmailPlaceHolder || (this.expanded && !this.email);
      }
      return this.canDisplaySelectEmailPlaceHolder(emails);
    },
    canDisplaySelectEmailPlaceHolder(emails) {
      return this.expanded && (!this.email || emails.includes(this.email.mailRemoteId));
    },
    /**
     * The search row's field has a new value: instant local matches apply
     * as soon as the debounce elapses, and the server search runs alongside. Clearing the
     * field returns to the normal folder view at once -- unless advanced criteria still
     * make a search (EXO-90838), which then runs without the text.
     *
     * @param {String} text the field's text
     * @returns {void}
     */
    onFilterUpdated(text) {
      window.clearTimeout(this.searchDebounceTimer);
      const term = (text || '').trim();
      if (!term && !this.advancedSearchActive) {
        this.clearSearch();
        return;
      }
      this.searchDebounceTimer = window.setTimeout(() => this.runSearch(term), SEARCH_DEBOUNCE_MS);
    },
    /**
     * Runs the search for a text, with the advanced criteria that stand, and writes it
     * into the page address (EXO-90838).
     *
     * @param {String} term the search box's text, may be empty under advanced criteria
     * @returns {void}
     */
    runSearch(term) {
      this.searchTerm = term;
      this.cancelSelectMode();
      this.runSearchArms();
      this.syncSearchUrl();
    },
    /**
     * Whether a folder has a search: not a view -- Scheduled (EXO-90434), Suggestions
     * (EXO-90851) --, and not the
     * owner's Trash or Spam in a shared mailbox (EXO-90590) -- the server searches
     * neither, as the platform's search leaves them out. Any other folder of a shared
     * mailbox is searched in the copy of it kept here; the user's own folders are
     * searched as before.
     *
     * @param {String} folder a folder key
     * @returns {Boolean} true when the search box searches it
     */
    isFolderSearchable(folder) {
      if (isMailboxView(folder)) {
        return false;
      }
      const role = this.$emailConnectorMailBoxService.sharedFolderRole(folder);
      return role !== 'TRASH' && role !== 'JUNK';
    },
    /**
     * Closes and empties the search row's field (EXO-90838).
     *
     * @returns {void}
     */
    resetSearchField() {
      this.searchFieldOpen = false;
      this.searchFieldText = '';
    },
    /**
     * The search of the folder shown, beside the instant local matches: an IMAP SEARCH
     * on the server in the user's own mailbox, the copy kept here of the folder in a
     * shared one (EXO-90590). The request id guards against out-of-order answers: only
     * the latest term's response may land. The server arm of an advanced search
     * (EXO-90838) runs under the local arm's id, so neither drops the other's answer.
     *
     * @param {Number} requestId the search's request id; a new one by default
     * @returns {void}
     */
    runServerSearch(requestId = ++this.searchRequestId) {
      const sharedMailbox = this.currentSharedMailbox;
      this.searchServerRunning = true;
      this.searchServerError = false;
      this.$emailConnectorMailBoxService.searchEmails(this.searchTerm, this.searchFolder, SEARCH_PAGE_SIZE, this.favoriteOnly, this.unreadOnly, this.searchCriteria)
        .then(page => {
          if (requestId !== this.searchRequestId) {
            return;
          }
          this.searchServerResults = this.withLocalFavorites(page?.results || [], requestId);
          this.searchTotalMatches = page?.totalMatches || 0;
          this.searchScanned = page?.scanned || 0;
        })
        .catch(async () => {
          if (requestId !== this.searchRequestId) {
            return;
          }
          // In a shared mailbox, a failure may be the share withdrawn: asked before it is
          // shown, and re-checked after, since a later search or a switch may have taken
          // over while the answer was on its way.
          if (sharedMailbox && (await this.leftSharedMailboxAfterFailure(sharedMailbox)
              || requestId !== this.searchRequestId)) {
            return;
          }
          // The instant local matches stay listed; only flag that the whole-mailbox
          // pass could not run.
          this.searchServerError = true;
          this.searchServerResults = [];
          this.searchTotalMatches = 0;
        })
        .finally(() => {
          if (requestId === this.searchRequestId) {
            this.searchServerRunning = false;
          }
        });
    },
    // Adopt a server search answer without letting it undo a favorite toggled while
    // it was in flight: such an answer was built from the FLAGS the server held
    // BEFORE the \Flagged push, so its starred is stale for those messages — and
    // since every hit now carries the flag, adopting it as is puts the star back out
    // (the list row would show it, the search row would not, until the next search).
    // Only acknowledged overrides older than this request are dropped: this answer left
    // after the server took their flag -- it does reflect them -- and keeping them would
    // outlive a favorite changed meanwhile from another mail client. An unacknowledged
    // one is kept regardless, because the push it belongs to had not reached the server
    // when this answer was built, whether the search was issued before the
    // acknowledgement or merely answered before it. Keyed by folder and UID: UIDs are
    // per-folder, so the same number elsewhere is another message.
    withLocalFavorites(results, requestId) {
      if (!this.favoriteOverrides.size) {
        return results;
      }
      this.favoriteOverrides.forEach((override, key) => {
        // An override whose push is still travelling is never stale, whatever
        // generation this answer carries — the server had not taken the flag when it
        // was built, so its starred cannot be the truth for this message yet.
        if (override.acknowledged && override.searchRequestId < requestId) {
          this.favoriteOverrides.delete(key);
        }
      });
      return results.map(result => {
        const override = this.favoriteOverrides.get(favoriteKey(result.folder, result.mailRemoteId));
        return override ? { ...result, starred: override.favorite } : result;
      });
    },
    /**
     * Whether a listed mail passes the Favorites and Unread chips, which narrow the
     * folder's list and the Suggestions view's alike (EXO-90892); the filters combine,
     * each narrowing what the other left.
     * <p>
     * Favorites: in a folder the server already answered with the favorite subset;
     * filtering again here makes a just-unfavorited message leave the list at once
     * instead of waiting for the next reload, and on the Suggestions view, whose mails
     * are its own read's, it is the whole of the filter.
     * <p>
     * Unread: the one message being read stays listed even once marked read: opening a
     * mail under the Unread filter must not yank the reader out from under the user for
     * the select-an-email placeholder. Folder as well as UID: a UID is only unique within
     * its folder, and the open reader can now hold a message from another one
     * (openMailFromOutside, openSearchResult), so comparing the number alone would spare
     * an unrelated read message that happens to share it.
     *
     * @param {Object} email the listed mail
     * @returns {Boolean} true when it is shown
     */
    matchesListChips(email) {
      if (this.favoriteOnly && !email.starred) {
        return false;
      }
      return !this.unreadOnly || !email.read
        || !!this.email
          && email.mailRemoteId === this.email.mailRemoteId
          && (email.folder || this.currentFolder) === (this.email.folder || this.currentFolder);
    },
    /**
     * Whether a search hit passes the row's Unread and Favorites chips, which narrow the
     * search as they narrow the list -- they also travel to both searches, so they hold
     * for hits the list has never seen. A category view does not narrow a search
     * (EXO-90838): its chip is not on the search row, and the hits of eXo's copy and of
     * the mail server carry no categories to be matched against -- filtering them by
     * the view the list was opened on (the Inbox's Important) hid every one of them
     * under a count that still said they matched.
     *
     * @param {Object} result the hit
     * @returns {Boolean} true when it is shown
     */
    searchResultMatchesFilters(result) {
      if (this.favoriteOnly && !result.starred) {
        return false;
      }
      return !this.unreadOnly || !result.read;
    },
    /**
     * Ends the search: its text, its results, any answer still on its way, and its
     * advanced criteria and page address (EXO-90838).
     *
     * @returns {void}
     */
    clearSearch() {
      window.clearTimeout(this.searchDebounceTimer);
      // A selection made among the hits does not carry over to the folder's list, as
      // one made in the list does not carry into a search (runSearch): the two do not
      // hold the same rows (EXO-90871).
      if (this.searchActive) {
        this.cancelSelectMode();
      }
      // Invalidate any in-flight server answer.
      this.searchRequestId++;
      this.searchTerm = '';
      this.searchServerResults = [];
      this.searchTotalMatches = 0;
      this.searchServerRunning = false;
      this.searchServerError = false;
      this.resetAdvancedSearch();
    },
    /**
     * Opens one search hit: a cached one goes straight to the existing reader; an
     * uncached one is first pulled into the cache through the fetch endpoint.
     *
     * A second opening of the hit already on its way is ignored; another hit takes over
     * -- the request counter orders them, so a click on one hit is never dropped behind
     * an earlier one, the first hit opened automatically included. An automatic opening
     * (options.automatic, EXO-90414) neither reads the hit nor counts it as opened.
     *
     * @param {Object} result the hit ({mailRemoteId, folder, cached})
     * @param {Object} options {automatic}: whether the user did not ask for this hit
     * @returns {Promise<void>} resolved once the hit is on screen or refused
     */
    async openSearchResult(result, options = {}) {
      const key = `${result.folder || 'INBOX'}:${result.mailRemoteId}`;
      if (this.searchOpening && this.searchOpeningKey === key) {
        return;
      }
      this.searchOpening = true;
      this.searchOpeningKey = key;
      // What the hit was before this opening stamps its row read (markResultOpened).
      const wasRead = result.read;
      this.autoSelectPending = false;
      // One request among the reader's, as openMailFromOutside's.
      this.supersedeEmailRequest();
      const request = this.emailRequest;
      this.loading = true;
      this.emailRequestHoldsLoading = true;
      try {
        if (!result.cached) {
          await this.fetchSearchedEmail(result);
          // Superseded while the hit was being pulled in: nothing more to read.
          if (request !== this.emailRequest) {
            return;
          }
        }
        if (this.expanded) {
          this.markResultOpened(result, !options.automatic);
          const email = options.automatic
            ? await this.$emailConnectorMailBoxService.getEmailByRemoteId(result.mailRemoteId, result.folder, { broadcast: false })
            : await this.$emailConnectorMailBoxService.getEmailByRemoteId(result.mailRemoteId, result.folder);
          if (request !== this.emailRequest) {
            return;
          }
          this.email = email;
          this.selectEmailPlaceHolder = false;
          // Read in its own folder, as the narrow path's mail drawer reads it -- once:
          // not when it already was (EXO-90416).
          // Not an automatic opening: that one is read once the user stayed on it.
          if (!options.automatic) {
            this.updateEmailsReadStatus(true, [result.mailRemoteId], result.folder || 'INBOX', wasRead);
          }
          this.$root.$emit('set-opened', result.mailRemoteId);
        } else {
          // Handed over as they were before this opening: the mail drawer reads the hit
          // unless it knows it read already, and a row stamped read first told it so --
          // an unread hit was then never read on the server (EXO-90416). Stamped after.
          this.$root.$emit('open-email-detail-drawer', result.mailRemoteId, this.mergedSearchResults, this.syncInProgress, this.webmailUrl, true, false, result.folder);
          this.markResultOpened(result);
        }
      } catch (error) {
        // An opening superseded meanwhile is not the user's any more: no toast for it.
        if (request !== this.emailRequest) {
          return;
        }
        // A fetch refused because a synchronization is running (already retried
        // once) is a "one moment", not an error.
        const syncing = error?.status === 409;
        document.dispatchEvent(new CustomEvent('alert-message', {detail: {
          alertType: syncing ? 'warning' : 'error',
          alertMessage: this.$t(syncing ? 'emailConnector.mailBox.search.syncInProgress' : 'emailConnector.mailBox.search.openError'),
        }}));
      } finally {
        if (request === this.emailRequest) {
          this.releaseEmailRequest();
        }
        if (this.searchOpeningKey === key) {
          this.searchOpening = false;
        }
      }
    },
    // Pull an uncached hit into the local cache. A 409 means a synchronization
    // holds the mailbox for a moment — deliberately, to keep duplicate rows out —
    // so wait briefly and retry once before giving up.
    fetchSearchedEmail(result, retried) {
      return this.$emailConnectorMailBoxService.fetchSearchedEmail(result.mailRemoteId, result.folder)
        .catch(error => {
          if (error?.status === 409 && !retried) {
            return new Promise(resolve => window.setTimeout(resolve, SEARCH_FETCH_RETRY_MS))
              .then(() => this.fetchSearchedEmail(result, true));
          }
          throw error;
        });
    },
    /**
     * Reflects an open on the hit's own row: it is now cached, and read unless the
     * reader opened it on its own (it is read once the user stayed on it).
     *
     * @param {Object} result the hit
     * @param {Boolean} read whether the opening reads it
     * @returns {void}
     */
    markResultOpened(result, read = true) {
      const serverRow = this.searchServerResults
        .find(row => row.mailRemoteId === result.mailRemoteId && row.folder === result.folder);
      if (serverRow) {
        this.$set(serverRow, 'cached', true);
        // Not in a shared mailbox without the right to keep read state (EXO-90590): the
        // hit keeps its state, as its row in the list does.
        if (read && canMarkReadIn(result.folder)) {
          this.$set(serverRow, 'read', true);
        }
      }
    },
    /**
     * A search hit the reader opened on its own was stayed on: its row turns read, as a
     * click would have turned it (listNavigationMixin).
     *
     * @param {Object} row the hit, or a listed message
     * @returns {void}
     */
    onAutoOpenedEmailRead(row) {
      if (this.searchActive) {
        this.markResultOpened(row);
      }
    },
    /**
     * The rows the list shows, for listNavigationMixin: one per hit in a search, one per
     * mail in the Suggestions view, keyed alike by folder and UID (EXO-90875), the
     * folder's conversations otherwise.
     *
     * @param {Array} rows the listed messages
     * @returns {Array} the rows
     */
    navigationEntriesOf(rows) {
      return this.searchActive || this.suggestionsView ? searchRows(rows) : threadRows(rows);
    },
    /**
     * Whether an action here took a message out of the listing before the server says
     * so -- for the folder's list and for the search results alike, so a hit acted on
     * leaves them too.
     * <p>
     * By folder as well as UID, in every one of the lists: a UID only numbers a message
     * within its folder, and the search results hold several folders at once, so the
     * number alone hid every other hit that happened to share it (EXO-90414). A move's
     * rows are looked for in two folders for the same reason.
     *
     * @param {Object} row a listed message or a search hit
     * @returns {Boolean} true when an action took it out
     */
    isOptimisticallyRemoved(row) {
      const folder = row.folder || this.currentFolder;
      const removed = entry => entry.id === row.mailRemoteId && entry.folder === folder;
      return [this.deletedEmailIds, this.archivedEmailIds, this.restoredEmailIds, this.purgedEmailIds,
        this.junkedEmailIds, this.unjunkedEmailIds, this.movedEmailIds].some(list => list.some(removed));
    },
    /**
     * The {folder, id} entries the optimistic removal lists record, for ids grouped by
     * the folder they are numbered in.
     *
     * @param {Array} groups [folder, ids] pairs (byOwnFolder)
     * @returns {Array} the entries
     */
    removalEntries(groups) {
      return groups.flatMap(([folder, ids]) => ids.map(id => ({ folder, id })));
    },
    /**
     * Closes the mailbox and forgets everything the next opening must not inherit:
     * search, filters, selection, the open mail and the optimistic removals.
     *
     * @returns {void}
     */
    close() {
      this.pinnedEmail = false;
      this.autoSelectPending = false;
      this.categoryWatchDeadline = null;
      this.refreshWatchDeadline = null;
      this.refreshWatchUntilDeadline = false;
      this.refreshWatchListedCount = null;
      this.refreshWatchQuietPolls = 0;
      this.stopAutoRefresh();
      this.clearSearch();
      // Nothing prunes an override until a server answer lands, so a user who toggles
      // stars and never searches again would keep the entries for the page's lifetime.
      this.favoriteOverrides.clear();
      // Also empty the search row's field for the next open.
      this.resetSearchField();
      document.dispatchEvent(new CustomEvent('refresh-user-email-setting'));
      this.cancelSelectMode();
      this.selectEmailPlaceHolder = false;
      this.supersedeEmailRequest();
      this.readerLoading = false;
      this.readerPartial = false;
      this.email = null;
      this.threadContext = null;
      this.emailBoxDrawer = false;
      this.favoriteOnly = false;
      this.unreadOnly = false;
      this.categoryViewId = null;
      this.selectedCategoryIds = [];
      this.filtersTouched = false;
      this.deletedEmailIds = [];
      this.archivedEmailIds = [];
      this.restoredEmailIds = [];
      this.purgedEmailIds = [];
      this.junkedEmailIds = [];
      this.unjunkedEmailIds = [];
      this.movedEmailIds = [];
      this.refreshPendingRows = [];
      this.endEmailDrag();
      // The next opening is on the user's own mailbox unless it names another.
      setCurrentSharedMailbox(null);
    },
    checkSetting() {
      this.$root.$emit('open-user-setting-drawer');
    },
    /**
     * Marks listed messages read or unread, locally and on the mail server.
     *
     * The one place in the mailbox that pushes a read status, which is why the
     * read-only folders are held back HERE rather than at each of the four places
     * that ask for one.
     *
     * The push is folder-aware now (EXO-89367): it opens the folder the ROW is listed
     * in and flags the message THAT folder holds at that id, so reading a message out
     * of Sent or Archive no longer clears the unread flag of whatever inbox message
     * happened to carry the same number. What is left of the old restriction is the
     * Trash, and for its own reason: marking a message the user has thrown away read is
     * not a state worth writing to their mail server.
     *
     * Not marked read locally either, deliberately: showing a trashed message turn
     * read would promise a state nothing is saving, and the next sync would take it
     * back.
     *
     * With a folder -- given by whoever acts on a search result or on the opened
     * message -- the ids are that folder's, and a listed row sharing a number in
     * another folder is left alone: it is another message (EXO-90416). A message of
     * that folder the listing does not hold is pushed all the same, its search row
     * stamped.
     *
     * Such a message is pushed only when it is not known to be in that state already:
     * the caller may say (knownRead, what it holds of the message), else the search row
     * or the opened message of that folder does. Opening a message outside the listing
     * -- from outside the mailbox, from a search -- reads it, once, in its own folder.
     *
     * The failure alert is asked for, never assumed (EXO-90444): only a caller that
     * knows the user asked for this read or unread passes userInitiated, and the
     * silence is what a caller gets by default. Opening a mail comes through here too
     * -- the reader, the conversation, the two-second dwell all read what they show --
     * and a mail deleted from another client before the next synchronization is
     * counted as a refused push by the server, so an alert here told the user their
     * click had failed when nothing of theirs had.
     *
     * @param {Boolean} read the status to apply
     * @param {Array} emailIds the IMAP UIDs to apply it to
     * @param {String} folder the folder they are numbered in, when the caller knows it
     * @param {Boolean} knownRead the read status the caller knows those messages to have
     * @param {Object} options {userInitiated}: whether the user asked for this read or
     *        unread, which is what the failure alert is shown for
     * @returns {void}
     */
    updateEmailsReadStatus(read, emailIds = [], folder = null, knownRead = null, options = {}) {
      const unlisted = [];
      const emailIdsToUpdate = emailIds.filter(id => {
        const email = this.emails.find(e => e.mailRemoteId === id && (!folder || (e.folder || 'INBOX') === folder));
        if (!email) {
          const known = folder && this.knownReadStatus(id, folder, knownRead);
          if (folder && canMarkReadIn(folder) && known !== read) {
            unlisted.push(id);
            // Counted only when the change is known to be one: a message of unknown
            // state may already have been read.
            if (typeof known === 'boolean') {
              this.adjustUnread(folder, read);
            }
          }
          return false;
        }
        // A read-only folder, or a shared mailbox without the right to keep read state:
        // the row keeps its state rather than showing one nothing saves.
        if (!canMarkReadIn(email.folder)) {
          return false;
        }
        if (email.read !== read) {
          this.$set(email, 'read', read);
          this.adjustUnread(email.folder || 'INBOX', read);
          return true;
        }
        return false;
      });
      // The answer's count is shown to whoever asked for the change, like every other
      // action's (EXO-90438). It used to be dropped on the floor: the row was flipped
      // here optimistically, the server reverted its own copy of the ones it could not
      // push, and the interface went on showing a state the next synchronization
      // silently took back -- the same silence the Drafts Delete was reported for, on
      // the one action that had not yet been wired to alertOnActionFailures. A rejected
      // request is the whole batch failing, which is also what stops it from being an
      // unhandled rejection in the console.
      //
      // Only to whoever asked for it (EXO-90444): the openings that read what they show
      // pass no userInitiated, and a refusal there is the mailbox catching up with the
      // mail server rather than anything the user did.
      //
      // Once per request, and a read status may take two: the listed rows go folder by
      // folder (byOwnFolder), and the search hits the listing does not hold go on their
      // own, below. A request that succeeds says nothing, so nothing is said twice.
      const pushReadStatus = (ids, ownFolder) =>
        this.$emailConnectorMailBoxService.updateEmailsReadStatus(ids, read, ownFolder)
          .then(result => result?.failedUpdates ?? 0, () => ids.length)
          .then(failures => {
            if (options.userInitiated) {
              this.alertOnActionFailures(failures, read && 'read' || 'unread');
            }
          });
      this.byOwnFolder(emailIdsToUpdate, folder).forEach(([ownFolder, ids]) => pushReadStatus(ids, ownFolder));
      if (unlisted.length) {
        this.hitsIn(folder, new Set(unlisted)).forEach(result => this.$set(result, 'read', read));
        pushReadStatus(unlisted, folder);
      }
    },
    /**
     * The rows of the lists of hits among the given messages of one folder: the search's
     * hits as the server and eXo's copy answered them (EXO-90838), and the Suggestions
     * view's mails as last read (EXO-90851) -- the rows a star or a read status set on a
     * hit is stamped on, so the hit shows it before the next answer (EXO-90871). The
     * instant matches are not among them: they are read off the listed rows, stamped on
     * their own.
     *
     * @param {String} folder the folder the UIDs are numbered in
     * @param {Set<Number>} ids the UIDs
     * @returns {Array} the hits
     */
    hitsIn(folder, ids) {
      return this.allHits().filter(result => (result.folder || 'INBOX') === folder && ids.has(result.mailRemoteId));
    },
    /**
     * Every row of the lists of hits the drawer holds: the search's, as the server and
     * eXo's copy answered them, and the Suggestions view's mails as last read.
     *
     * @returns {Array} the hits
     */
    allHits() {
      return [...this.searchServerResults, ...this.searchLocalResults, ...waitingSuggestionMails()];
    },
    /**
     * Moves a folder's unread count by one message read or unread here, until the next
     * load brings the server's count (EXO-90415).
     *
     * @param {String} folder the folder the message is numbered in
     * @param {Boolean} read whether it was read (one fewer unread) or unread (one more)
     * @returns {void}
     */
    adjustUnread(folder, read) {
      this.$set(this.unreadAdjustments, folder, (this.unreadAdjustments[folder] || 0) + (read ? -1 : 1));
    },
    /**
     * Reads the categories' subcategories the first time the drawer goes full screen,
     * where the column's unread counts need them, or the narrow 3-dots menu first opens
     * on its categories, which show the same counts (EXO-90881) -- never for a narrow
     * drawer whose menu stays shut -- and keeps them for the page's lifetime.
     *
     * @returns {Promise<void>} resolved once they are read
     */
    ensureCategorySubtrees() {
      if (!this.categorySubtreesPromise) {
        this.categorySubtreesPromise = this.emailCategoryIdsPromise
          .then(() => this.readCategorySubtrees())
          .catch(() => null);
      }
      return this.categorySubtreesPromise;
    },
    /**
     * Reads each category's subcategories once the categories are known, for the
     * column's unread counts. A category whose subcategories cannot be read counts on
     * its own id alone.
     *
     * @returns {Promise<void>} resolved once every category is read
     */
    readCategorySubtrees() {
      return Promise.all(this.emailCategories.map(category =>
        Promise.resolve(this.$emailConnectorMailBoxService.getSubcategoryIds(category.id))
          .catch(() => null)
          .then(ids => this.$set(this.categorySubtrees, category.id, ids?.length ? ids : [category.id]))));
    },
    /**
     * Throws the selected drafts away — the Drafts folder's own destructive action
     * (EXO-90438), where Delete, Archive, "Mark as spam" and "Move to..." are withheld
     * because the server refuses all four on a draft and counts them as failures.
     *
     * One request per draft, bounded (see the service's discardDrafts): discarding is a
     * per-draft operation taken under that draft's own lock, not a folder move, so
     * there is no bulk endpoint to prefer to it.
     *
     * The list is re-read ONCE when the whole batch has answered, rather than the rows
     * being hidden as the mail actions hide theirs: a draft that has never been pushed
     * to the mail server carries no UID, and the optimistic-hiding machinery here is
     * keyed by UID throughout. Re-reading is both correct and honest — what the user
     * sees afterwards is what the server holds.
     *
     * Through refresh-email-box rather than by calling loadEmailBox() here, and that is
     * not a detail: a conversation open beside the list renders its draft strip from
     * its own fetched messages, and that event is the ONE signal it reloads them on
     * (EmailConnectorMailBoxDrawerThreadContent) — which is why the composer's Discard
     * and the strip's own both emit it. Calling loadEmailBox() directly refreshed the
     * listing and left the strip showing a draft that no longer exists, with a Resume
     * button that would write it back under the same local id.
     *
     * @param {Array<String>} draftLocalIds the drafts to discard
     * @returns {void}
     */
    discardDrafts(draftLocalIds = []) {
      if (!draftLocalIds.length) {
        return;
      }
      this.$emailConnectorMailBoxService.discardDrafts(draftLocalIds)
        .then(outcome => this.alertOnDiscardOutcome(outcome, draftLocalIds.length))
        .finally(() => this.$root.$emit('refresh-email-box'));
    },
    /**
     * Says what became of a bulk discard, and says nothing when everything went.
     *
     * A partial failure is reported as a ratio rather than as a bare count of failures:
     * "4 of 6 discarded" is what the user needs to hear when they are looking at a list
     * that still holds two rows they asked to be rid of, and a count on its own reads as
     * if the whole thing had failed.
     *
     * A draft the server refused with a 409 is counted and named apart: it means the
     * mail is already on its way out, which is not something a retry fixes, and telling
     * the user to try again would be wrong. When that is the ONLY thing that happened,
     * it is said on its own — "1 draft cannot be discarded" in front of it would be a
     * second sentence about the same draft.
     *
     * No "See" link, unlike alertOnActionFailures: that one offers to reload because it
     * leaves the listing showing rows the server has put back, and this one has already
     * re-read the list by the time it is read.
     *
     * @param {Object} outcome the service's { discarded, failed, conflicted }
     * @param {Number} total how many drafts were sent
     * @returns {void}
     */
    alertOnDiscardOutcome({ discarded = 0, failed = 0, conflicted = 0 } = {}, total = 0) {
      if (failed + conflicted <= 0) {
        return;
      }
      const sendingKey = `emailConnector.mailBox.list.drawer.discard.${conflicted === 1 && 'sending' || 'sendings'}.error`;
      const sending = conflicted > 0 && this.$t(sendingKey, { 0: conflicted });
      let message;
      if (discarded === 0 && failed === 0) {
        message = sending;
      } else if (discarded > 0) {
        message = this.$t('emailConnector.mailBox.list.drawer.discard.partial.error', { 0: discarded, 1: total });
      } else {
        const key = `emailConnector.mailBox.list.drawer.discard.${failed === 1 && 'email' || 'emails'}.error`;
        message = this.$t(key, { 0: failed });
      }
      if (sending && message !== sending) {
        message = `${message} ${sending}`;
      }
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'error',
        alertMessage: message,
      }}));
    },
    /**
     * The folder a message id belongs to — the ROW's own, which is the only one the
     * server can address it by.
     *
     * Looked up in the three places this drawer holds rows, and they genuinely differ:
     * the listed window is one folder's, but a server search result carries whichever
     * folder it was found in, and the opened message keeps the folder it was opened
     * from. Sending the LISTED folder instead would be right for the list and wrong for
     * both of the others.
     *
     * Falls back to INBOX for an id from none of the three, which is what a row written
     * before the mailbox held other folders means.
     *
     * @param {Number} mailRemoteId the message's IMAP UID
     * @param {String} folder the folder, when the caller already knows it
     * @returns {String} the folder that id is numbered in
     */
    folderOfEmail(mailRemoteId, folder = null) {
      return folder || this.rowOfEmail(mailRemoteId)?.folder || 'INBOX';
    },
    /**
     * What this drawer knows of a message's read status outside the listing: the
     * caller's word first, then the search row, then the opened message, of that folder.
     *
     * @param {Number} mailRemoteId the message's IMAP UID
     * @param {String} folder the folder it is numbered in
     * @param {Boolean} knownRead the caller's word, if any
     * @returns {Boolean} the status, or null when unknown
     */
    knownReadStatus(mailRemoteId, folder, knownRead) {
      if (typeof knownRead === 'boolean') {
        return knownRead;
      }
      const result = this.hitOf(mailRemoteId, folder);
      if (result && typeof result.read === 'boolean') {
        return result.read;
      }
      if (this.email?.mailRemoteId === mailRemoteId && (this.email.folder || 'INBOX') === folder
          && typeof this.email.read === 'boolean') {
        return this.email.read;
      }
      return null;
    },
    /**
     * The row this drawer holds for a message id, from the three places it holds rows
     * -- see folderOfEmail for why they genuinely differ. Null for an id from none of
     * them.
     *
     * Without a folder the listing answers first, which is right for every action
     * started from the folder's own list; an action on a search result or on the
     * opened message passes the folder it acts in, because the listing may hold another
     * message under the same number -- and acting on it would move, delete or flag the
     * wrong mail on the mail server (EXO-90416).
     *
     * @param {Number} mailRemoteId the message's IMAP UID
     * @param {String} folder the folder it is numbered in, when the caller knows it
     * @returns {Object} the row, or null
     */
    rowOfEmail(mailRemoteId, folder = null) {
      const inFolder = (row, fallback) => !folder || (row.folder || fallback) === folder;
      return (this.emails || []).find(email => email.mailRemoteId === mailRemoteId && inFolder(email, 'INBOX'))
        || this.hitOf(mailRemoteId, folder)
        || (this.email?.mailRemoteId === mailRemoteId && inFolder(this.email, 'INBOX') ? this.email : null);
    },
    /**
     * One message among the lists of hits (see hitsIn): the search's, the Suggestions
     * view's -- what the drawer knows of a row the folder's list does not hold, for a
     * move's Undo (its Message-ID, which a Suggestions mail carries) and for the read
     * state a toggle starts from (EXO-90871).
     *
     * @param {Number} mailRemoteId the UID
     * @param {String} folder the folder it is numbered in; any when null
     * @returns {Object} the hit, or undefined
     */
    hitOf(mailRemoteId, folder = null) {
      return this.allHits()
        .find(result => result.mailRemoteId === mailRemoteId && (!folder || (result.folder || 'INBOX') === folder));
    },
    /**
     * Groups message ids by the folder each one is listed in, so one request goes out
     * per folder rather than one request carrying ids the server cannot tell apart.
     *
     * In a plain listing this yields a single group — a folder window holds one folder's
     * rows. It yields more than one when the selection came from a search across
     * folders, and that is the case the grouping exists for.
     *
     * @param {Array<Number>} emailIds the ids to act on
     * @param {String} folder the folder they are all numbered in, when the caller knows it
     * @returns {Array} [folder, ids] pairs, empty when there is nothing to do
     */
    byOwnFolder(emailIds = [], folder = null) {
      if (folder) {
        return emailIds.length ? [[folder, emailIds]] : [];
      }
      const groups = new Map();
      emailIds.forEach(id => {
        const folder = this.folderOfEmail(id);
        groups.set(folder, (groups.get(folder) || []).concat(id));
      });
      return Array.from(groups.entries());
    },
    /**
     * Toggles the favorite-only view from the chip row, reloading the listed folder (the
     * favorite subset is answered server-side). Not on the Suggestions view, whose mails
     * are its own read's, narrowed here (suggestionMails, EXO-90892): no listing serves
     * it a favorite subset.
     *
     * @returns {void}
     */
    onToggleFavoriteFilter() {
      this.filtersTouched = true;
      this.favoriteOnly = !this.favoriteOnly;
      this.cancelSelectMode();
      if (this.suggestionsView) {
        return;
      }
      this.loading = true;
      this.loadEmailBox().finally(() => this.loading = false);
    },
    // Toggle the unread-only view from the chip row; purely client-side, so no
    // reload — the list recomputes from the loaded window.
    toggleUnreadFilter() {
      this.filtersTouched = true;
      this.unreadOnly = !this.unreadOnly;
      this.cancelSelectMode();
    },
    // The Important chip: a shortcut into (and out of) the Important category
    // view — the very state the ⋮ menu's Important entry drives, so the chip,
    // the menu highlight and the title can never disagree.
    toggleImportantView() {
      if (this.importantCategory) {
        this.openCategoryView(this.importantCategory.id);
      }
    },
    /**
     * Switches the list to one category -- from the folder column, the 3-dots menu or
     * the Important shortcut chip --, a view like Sent or Archive, not a checkbox:
     * single selection, replacing whatever category view was active. Picking the
     * active category again leaves the view, as does selecting any folder.
     * The Favorites and Unread chips survive the switch and combine with the
     * view (their chips stay on screen inside it, so nothing narrows the list
     * invisibly): Favorites' server-answered subset stays loaded and the
     * category narrows it client-side -- no reload needed either way.
     * <p>
     * A category narrows a folder's list. The Scheduled and Suggestions views have
     * lists of their own, which it does not narrow, so from either the category opens
     * on the inbox, as it does when picked there (EXO-90885). Nor does it narrow a
     * search's hits, which do not all say their categories: a search ends with the
     * pick, so the list shown is the category's -- opened, even when it was the one lit.
     *
     * @param {Number} categoryId the category id
     * @returns {void}
     */
    openCategoryView(categoryId) {
      this.filtersTouched = true;
      if (isMailboxView(this.currentFolder)) {
        this.onSwitchFolder('INBOX');
      }
      // A pick that ends a search opens the category, the one lit included: the
      // search's hits were on screen, not that category's list.
      const endedSearch = this.searchActive;
      if (endedSearch) {
        this.clearSearch();
        this.resetSearchField();
        // The category lit already: neither its watcher nor the list's fires, so the
        // reader leaves the hit and the category's first mail opens from here.
        if (this.categoryViewId === categoryId) {
          this.leaveUnlistedEmail();
          this.openFirstAfterNavigation();
          return;
        }
      }
      this.categoryViewId = !endedSearch && this.categoryViewId === categoryId ? null : categoryId;
    },
    /**
     * Shows the placeholder in place of a mail the list no longer holds. A search hit,
     * or a mail opened from the Favorites drawer, is often outside the listed folder
     * view; a background refresh must not knock it out for the placeholder.
     *
     * @returns {void}
     */
    leaveUnlistedEmail() {
      if (this.searchActive || this.pinnedEmail) {
        return;
      }
      if (this.email && !this.emails.some(e => e.mailRemoteId === this.email.mailRemoteId)) {
        this.selectEmailPlaceHolder = true;
      }
    },
    /**
     * Clears every filter narrowing the list -- the category view, the Unread and
     * Favorites chips -- as one navigation: the folder listed again as it holds it,
     * then its first mail opened in full screen (the empty list's "Clear filters").
     *
     * @returns {Promise<void>} resolved once the list is listed again
     */
    clearFilters() {
      this.filtersTouched = true;
      this.cancelSelectMode();
      if (this.expanded) {
        this.pinnedEmail = false;
        this.selectEmailPlaceHolder = true;
      }
      // One navigation, whichever filters were on: the list is re-listed -- reloaded
      // when Favorites narrowed it, since that subset is the server's -- and then its
      // first mail opens once, as after a folder switch; the folder-switch flag keeps
      // the category view's own opening from firing on the list still narrowed. The
      // Suggestions view's mails are its own read's, narrowed here: nothing to reload.
      const reload = this.favoriteOnly && !this.suggestionsView;
      const load = ++this.folderLoads;
      this.folderLoading = true;
      this.categoryViewId = null;
      this.selectedCategoryIds = [];
      this.unreadOnly = false;
      this.favoriteOnly = false;
      if (reload) {
        this.loading = true;
      }
      return (reload ? this.loadEmailBox() : Promise.resolve()).catch(() => null).finally(() => {
        if (reload) {
          this.loading = false;
        }
        if (load === this.folderLoads) {
          this.folderLoading = false;
          this.openFirstAfterNavigation();
        }
      });
    },
    /**
     * "Select several" from the ⋮ menu: enters the multi-select mode a row's checkbox
     * starts, with one row already ticked (EXO-90891) -- the row of the mail the reader
     * shows, else the first row of the list on screen. Nothing over a list with no row
     * to tick: a select mode with nothing selected is one it would end at once.
     *
     * @returns {void}
     */
    onEnterSelectMode() {
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return;
      }
      const keys = this.selectModeStartKeys();
      if (keys.length) {
        this.selectedEmails = keys;
        this.selectMode = true;
      }
    },
    /**
     * The selection keys of the row the menu's "Select several" ticks: as that row's
     * checkbox would tick it -- a conversation of the folder's list by its messages in
     * the row's folder, a search hit or a Suggestions mail alone. The reader's row in
     * full screen, else the first row listed that the server has listed already.
     *
     * @returns {Array<String>} the keys, empty when no row can be ticked
     */
    selectModeStartKeys() {
      const readerEmail = this.expanded && !this.selectEmailPlaceHolder ? this.email : null;
      const sameMail = (row, mail) => !!mail && row.mailRemoteId === mail.mailRemoteId
        && (row.folder || 'INBOX') === (mail.folder || 'INBOX');
      let rows;
      if (this.searchActive || this.suggestionsView) {
        const hits = this.listedEmails.filter(hit => !hit.refreshPending);
        const hit = hits.find(candidate => sameMail(candidate, readerEmail)) || hits[0];
        rows = hit ? [hit] : [];
      } else {
        const threads = this.$emailConnectorMailBoxService.groupEmailsByThread(this.emails)
          .filter(thread => !thread.latest.refreshPending);
        const thread = threads.find(candidate => candidate.emails.some(message => sameMail(message, readerEmail))) || threads[0];
        rows = thread ? this.$emailConnectorMailBoxService.threadRowsInFolder(thread.latest, thread) : [];
      }
      return rows.map(selectionKey);
    },
    /**
     * Sets what is selected, and ends the select mode once nothing is (EXO-90891): the
     * last row unticked, or the select-all row cleared, give the rows their avatars back.
     *
     * @param {Array<String>} keys the selection keys
     * @returns {void}
     */
    setSelectedEmails(keys) {
      this.selectedEmails = keys;
      if (!keys.length) {
        this.selectMode = false;
      }
    },
    /**
     * Patches the favorite flag on every copy this drawer holds: the cached folder
     * window (which the list rows and the search's local matches derive from),
     * the server search hits, and the opened message. No service call here —
     * this is also how a refused push is rolled back visually.
     *
     * @param {boolean} favorite the flag value to show
     * @param {Array<number>} emailIds the IMAP UIDs of the messages, within `folder`
     * @param {string} folder the folder those UIDs are numbered in
     * @param {boolean} acknowledged whether the value carried here is already the
     *          mail server's: false for an optimistic toggle whose \Flagged push
     *          is still travelling, true for the revert broadcast below (which
     *          exists precisely because the server refused) and for a change
     *          another app made and had confirmed
     * @returns {void}
     */
    applyEmailsFavoriteStatus(favorite, emailIds = [], folder = 'INBOX', acknowledged = false) {
      const ids = new Set(emailIds);
      // The rows of that folder only, like the two copies below: a row of another
      // folder happening to share the UID is another message.
      (this.emailBox?.emails || []).forEach(email => {
        if ((email.folder || this.currentFolder) === folder && ids.has(email.mailRemoteId)) {
          this.$set(email, 'starred', favorite);
        }
      });
      // A server hit is a snapshot of the FLAGS as they were when the search ran, so
      // the toggled rows still have to be stamped even though hits now carry the
      // flag -- and so are a hit of eXo's copy (EXO-90838) and a mail of the Suggestions
      // view, whose star the row offers too (EXO-90871). That folder's hits only: UIDs
      // are per-folder.
      this.hitsIn(folder, ids).forEach(result => this.$set(result, 'starred', favorite));
      // And remember it, so a search answer still in flight — which left before the
      // push and therefore reports the old flag — cannot undo the stamp when it lands.
      // While the push is unacknowledged the entry is immune from pruning whatever
      // generation an answer carries: an answer can *land* before the acknowledgement
      // as easily as it can be issued before it, and the star was lost either way.
      // restampFavoriteOverrides() marks it acknowledged and moves it onto the
      // generation current at that moment, which is when pruning may resume.
      ids.forEach(mailRemoteId => this.favoriteOverrides.set(favoriteKey(folder, mailRemoteId), {
        favorite,
        searchRequestId: this.searchRequestId,
        acknowledged,
      }));
      if (this.email && ids.has(this.email.mailRemoteId) && (this.email.folder || 'INBOX') === folder) {
        this.$set(this.email, 'starred', favorite);
      }
    },
    // Favorite/unfavorite messages: optimistic locally, then pushed to the mail server
    // (it is the server's own \Flagged flag). The push's outcome is REAL, not
    // assumed: the answer counts the messages the server refused — the backend
    // already reverted those in its cache, so the interface must not leave
    // their favorite lit either, or the next synchronization silently takes it
    // away after the user believed the message was favorite.
    onUpdateEmailFavoriteStatus(favorite, emailIds = [], folder = 'INBOX') {
      if (!emailIds.length) {
        return;
      }
      this.applyEmailsFavoriteStatus(favorite, emailIds, folder);
      this.$emailConnectorMailBoxService.updateEmailsFavoriteStatus(emailIds, favorite, folder)
        .then(result => {
          const failedUpdates = result?.failedUpdates ?? 0;
          if (failedUpdates > 0 && failedUpdates < emailIds.length) {
            // A partial refusal is the one outcome where the correct value is NOT known
            // per message: the answer carries a count, not which ids it refused. So the
            // overrides for the batch are dropped rather than asserted — claiming the
            // requested star for a message the server rejected, and marking it the
            // server's own truth, is worse than claiming nothing. loadEmailBox() below
            // carries the truth for the listed window, and the next search answer
            // carries the server's own flags for the search rows.
            emailIds.forEach(mailRemoteId => {
              const override = this.favoriteOverrides.get(favoriteKey(folder, mailRemoteId));
              // Guarded exactly as the restamp is: an entry a later toggle replaced
              // belongs to that toggle's own confirmation, and dropping it here would
              // leave that toggle's optimistic star with nothing protecting it.
              if (override && override.favorite === favorite) {
                this.favoriteOverrides.delete(favoriteKey(folder, mailRemoteId));
              }
            });
          } else {
            // Every id settled the same way, so the value is known: acknowledge it. For
            // an all-failed batch the revert broadcast below overwrites this with the
            // rolled-back value, itself acknowledged.
            this.restampFavoriteOverrides(favorite, emailIds, folder);
          }
          if (failedUpdates > 0) {
            this.onFavoriteUpdateFailed(favorite, emailIds, failedUpdates, folder);
          }
        })
        .catch(() => this.onFavoriteUpdateFailed(favorite, emailIds, emailIds.length, folder));
    },
    // Move the confirmed overrides onto the search generation in flight NOW that the
    // server has taken the flag. Until this runs an override carries the generation of
    // the optimistic toggle, which any search issued while the push travelled would
    // outrank -- and that search's answer, built from the FLAGS as they were before the
    // push, would put the star back out. An entry whose favorite no longer matches was
    // overwritten by a later toggle; it belongs to that toggle's own confirmation.
    restampFavoriteOverrides(favorite, emailIds = [], folder = 'INBOX') {
      emailIds.forEach(mailRemoteId => {
        const override = this.favoriteOverrides.get(favoriteKey(folder, mailRemoteId));
        if (override && override.favorite === favorite) {
          override.acknowledged = true;
          override.searchRequestId = this.searchRequestId;
        }
      });
    },
    // Reflect a refused push. When everything failed (or the lone message did),
    // the exact set to roll back is known: broadcast the revert so every copy —
    // list rows, reader, detail drawer — flips back. When only part of a bulk
    // toggle failed, the server does not say which ones, but its cache is
    // already truthful: reload the listed window from it.
    onFavoriteUpdateFailed(favorite, emailIds, failedUpdates, folder = 'INBOX') {
      if (failedUpdates >= emailIds.length) {
        // Acknowledged: the server refusing the push is itself the answer, so the
        // reverted value is the server's own. Left unacknowledged it would be immune
        // from pruning and outlive a change made later from another mail client.
        this.$root.$emit('apply-email-favorite-status', !favorite, emailIds, folder, true);
      } else {
        this.loadEmailBox();
      }
      const errorKey = favorite
        ? (failedUpdates === 1 && 'emailConnector.mailBox.list.drawer.addFavorite.email.error' || 'emailConnector.mailBox.list.drawer.addFavorite.emails.error')
        : (failedUpdates === 1 && 'emailConnector.mailBox.list.drawer.removeFavorite.email.error' || 'emailConnector.mailBox.list.drawer.removeFavorite.emails.error');
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'error',
        alertMessage: this.$t(errorKey, { 0: failedUpdates }),
      }}));
    },
    /**
     * Moves conversations to the Trash, one request per folder their listed rows are
     * in; the server takes each conversation's other messages along (EXO-89942), and
     * the Trash listing shows the rows at once (fileIntoHiddenFolder).
     *
     * The count in the answer is the message the user gets, and it now counts things it
     * never used to: a message the server does not have at that id is a FAILED delete,
     * not a quiet nothing (EXO-89367). Before, deleting from Sent removed the row on
     * screen, answered success, and the message was still there after a reload.
     *
     * @param {Array<Number>} emailIdsToDelete the IMAP UIDs to delete
     * @param {String} folder the folder they are numbered in, when the emitter knows it (a
     *   search result, the opened message); otherwise each row's own
     * @returns {void}
     */
    deleteEmails(emailIdsToDelete = [], folder = null) {
      this.fileIntoHiddenFolder(emailIdsToDelete, 'TRASH', 'delete', (ids, ownFolder) =>
        this.$emailConnectorMailBoxService.deleteEmails(ids, ownFolder, true)
          .then(deleteResult => deleteResult.failedDeletions ?? 0), folder);
    },
    /**
     * The shared body of deleteEmails and markAsJunk: files the listed rows into the
     * Trash or the Junk folder, one request per folder they are listed in, as WHOLE
     * conversations (EXO-89942 — the server takes the conversation's other messages
     * along, the user's own replies in Sent above all, so the result is the one Gmail
     * gives), and shows them in the destination at once.
     *
     * Every surface that emits a delete or a "Mark as spam" here acts on a
     * conversation (the row's ⋮ menu, the swipe, the reader's toolbar, the bulk
     * toolbar), which is why the conversation flag is not a parameter of this method.
     *
     * Grouping happens BEFORE the rows are hidden: the listing is a computed that
     * filters out the hidden ids, so hiding first would leave folderOfEmail with
     * nothing to read — every request would then be addressed to the INBOX default
     * and refused by the server (EXO-89367). The rows are snapshotted at the same
     * moment, for the same reason: they are what the Trash or Junk listing shows
     * until the server's own re-read lists them (rememberMovedRows — a delete is a
     * move into the Trash, EXO-89966's mechanics apply unchanged), and a request the
     * server refused, in whole or in part, takes its remembered rows out again before
     * the error toast (they never reached the folder).
     *
     * @param {Array<Number>} emailIds the IMAP UIDs to file
     * @param {String} target the hidden folder's key, TRASH or JUNK
     * @param {String} action the alert's verb key (see alertOnActionFailures)
     * @param {Function} request (ids, folder) => Promise<Number> — the request for one
     *   folder's ids, resolving with how many failed
     * @param {String} actingFolder the folder the ids are numbered in, when the emitter
     *   knows it (a search result, the opened message)
     * @returns {void}
     */
    fileIntoHiddenFolder(emailIds, target, action, request, actingFolder = null) {
      const groups = this.byOwnFolder(emailIds, actingFolder);
      const filed = groups.map(([folder, ids]) =>
        this.rememberMovedRows(ids.map(id => ({ ...this.rowOfEmail(id, folder), folder })), target));
      const hidden = target === 'JUNK' ? this.junkedEmailIds : this.deletedEmailIds;
      hidden.push(...this.removalEntries(groups));
      groups.forEach(([folder, ids], index) =>
        request(ids, folder)
          .then(failures => failures, () => ids.length)
          .then(failures => {
            if (failures > 0) {
              this.forgetRefreshPendingRows(filed[index]);
            }
            this.alertOnActionFailures(failures, action);
            this.rereadSuggestionsIfListed();
          }));
    },
    /**
     * Reads the Suggestions view's mails again once an action moved a mail out of its
     * folder, while the view is listed (EXO-90871): the row an action hid comes back
     * under its new folder and UID when its suggestion still waits, and leaves the count
     * when it does not -- as the folder's list is re-read after its own actions.
     *
     * @returns {void}
     */
    rereadSuggestionsIfListed() {
      if (this.suggestionsView) {
        refreshWaitingSuggestions(true);
      }
    },
    /**
     * Puts trashed messages back where they came from — the user's own to Sent, the
     * others to the inbox (EXO-89942).
     *
     * Optimistic, like delete and archive: the rows leave the Trash listing at once and
     * an alert says how many did not make it. Once the server has said which went
     * where, the rows show in their destination too, until its re-read lists them
     * (restoreFromHiddenFolder).
     *
     * @param {Array} emailIdsToRestore the IMAP UIDs, within the Trash folder
     * @returns {void}
     */
    restoreEmails(emailIdsToRestore = []) {
      this.restoreFromHiddenFolder(emailIdsToRestore, 'TRASH', this.restoredEmailIds, 'restore', ids =>
        this.$emailConnectorMailBoxService.restoreEmails(ids)
          .then(restoreResult => ({ failures: restoreResult.failedRestores ?? 0, toSent: restoreResult.restoredToSent })));
    },
    /**
     * The shared body of restoreEmails and restoreFromJunk: takes the listed rows out
     * of the Trash or the Junk folder at once, and once the server has answered shows
     * each one in the folder it went back to — Sent for the user's own messages, the
     * inbox for the others (EXO-89942; the server decides and says which ids went to
     * Sent) — until the server's own re-read of those folders lists them
     * (rememberMovedRows, EXO-89966's mechanics).
     *
     * The rows are snapshotted BEFORE they are hidden, as fileIntoHiddenFolder does
     * and for its reason. They are remembered only once the answer is in, because the
     * destination is the server's to say; and only when every id went back: after a
     * partial failure the drawer does not know which rows moved, and a remembered row
     * for a message still in the Trash would be a lie the listing tells for minutes.
     * The rows that did move surface with the server's re-read seconds later.
     *
     * @param {Array<Number>} emailIds the IMAP UIDs, within the hidden folder
     * @param {String} origin the hidden folder's key, TRASH or JUNK
     * @param {Array<Number>} hidden the drawer's list of optimistically hidden ids
     * @param {String} action the alert's verb key (see alertOnActionFailures)
     * @param {Function} request ids => Promise<{failures, toSent}> — the request,
     *   resolving with how many failed and which ids went back to Sent
     * @returns {void}
     */
    restoreFromHiddenFolder(emailIds, origin, hidden, action, request) {
      if (!emailIds.length) {
        return;
      }
      const rows = emailIds.map(id => ({ ...this.rowOfEmail(id, origin), folder: origin }));
      hidden.push(...this.removalEntries([[origin, emailIds]]));
      request(emailIds)
        .then(({ failures, toSent }) => {
          if (failures === 0) {
            const sentBack = new Set(toSent || []);
            this.rememberMovedRows(rows.filter(row => sentBack.has(row.mailRemoteId)), 'SENT');
            this.rememberMovedRows(rows.filter(row => !sentBack.has(row.mailRemoteId)), 'INBOX');
          }
          this.alertOnActionFailures(failures, action);
        })
        .catch(() => this.alertOnActionFailures(emailIds.length, action));
    },
    /**
     * Removes trashed messages from the mail server for good.
     *
     * The confirmation is the caller's, not this method's: it is asked once, where the
     * user clicked, so this stays the single place that actually sends the request.
     *
     * @param {Array} emailIdsToPurge the IMAP UIDs, within the Trash folder
     * @returns {void}
     */
    purgeEmails(emailIdsToPurge = []) {
      if (!emailIdsToPurge.length) {
        return;
      }
      this.purgedEmailIds.push(...this.removalEntries([['TRASH', emailIdsToPurge]]));
      this.$emailConnectorMailBoxService.purgeEmails(emailIdsToPurge)
        .then(purgeResult => this.alertOnActionFailures(purgeResult.failedPurges ?? 0, 'purge'))
        .catch(() => this.alertOnActionFailures(emailIdsToPurge.length, 'purge'));
    },
    /**
     * Moves conversations to the Spam folder — "Mark as spam" — one request per
     * folder their listed rows are in, exactly as the delete is sent; the server takes
     * each conversation's other messages along (EXO-89942).
     *
     * Optimistic like the delete: the rows leave the listing at once, show in the Spam
     * listing at once (fileIntoHiddenFolder), and an alert says how many did not make
     * it.
     *
     * @param {Array<Number>} emailIdsToJunk the IMAP UIDs to report as spam
     * @param {String} folder the folder they are numbered in, when the emitter knows it (a
     *   search result, the opened message); otherwise each row's own
     * @returns {void}
     */
    markAsJunk(emailIdsToJunk = [], folder = null) {
      this.fileIntoHiddenFolder(emailIdsToJunk, 'JUNK', 'junk', (ids, ownFolder) =>
        this.$emailConnectorMailBoxService.markAsJunk(ids, ownFolder, true)
          .then(junkResult => junkResult.failedJunkMoves ?? 0), folder);
    },
    /**
     * Puts quarantined messages back where they came from — "Not spam": the user's
     * own to Sent, the others to the inbox (EXO-89942), shown there at once as the
     * Trash restore shows its rows (restoreFromHiddenFolder).
     *
     * @param {Array} emailIdsToRestore the IMAP UIDs, within the Spam folder
     * @returns {void}
     */
    restoreFromJunk(emailIdsToRestore = []) {
      this.restoreFromHiddenFolder(emailIdsToRestore, 'JUNK', this.unjunkedEmailIds, 'notJunk', ids =>
        this.$emailConnectorMailBoxService.restoreFromJunk(ids)
          .then(restoreResult => ({ failures: restoreResult.failedJunkRestores ?? 0, toSent: restoreResult.restoredToSent })));
    },
    /**
     * The error alert every one of the six mail actions raises, and the place the
     * partial-failure story is told: a selection can fail halfway, the earlier messages
     * having already moved, so the count is what is shown rather than "it failed".
     *
     * One alert for all of them rather than a copy per action, because the count they
     * are reporting only recently started meaning the same thing in all of them: a
     * delete or an archive the mail server did not perform used to be counted as nothing
     * at all and shown as a success (EXO-89367). The i18n keys differ only by the verb,
     * which is what made read/unread cheap to add once it turned out to be the last
     * action still throwing its own count away (EXO-90438).
     *
     * Nothing is put back into the listing on failure. The failed rows are back in the
     * database (the backend re-created them), so the honest way to see them again is the
     * reload the alert's link offers — re-inserting them here from client-side memory
     * would be this drawer guessing at what the server decided.
     *
     * @param {Number} failures how many messages the action could not be applied to
     * @param {String} action 'delete', 'archive', 'restore', 'purge', 'junk', 'notJunk',
     *        'move', 'undoMove', 'categorize', 'read' or 'unread', which picks the
     *        message
     * @returns {void}
     */
    alertOnActionFailures(failures, action) {
      if (failures <= 0) {
        return;
      }
      const key = `emailConnector.mailBox.list.drawer.${action}.${failures === 1 && 'email' || 'emails'}.error`;
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'error',
        alertMessage: this.$t(key, { 0: failures }),
        alertLinkText: this.$t('emailConnector.mailBox.list.drawer.see.label'),
        alertLinkCallback: () => this.$emailConnectorCommonService.openEmailBox(),
      }}));
    },
    /**
     * Moves messages to the Archive, one request per folder they are listed in.
     *
     * @param {Array<Number>} emailIdsToArchive the IMAP UIDs to archive
     * @param {String} folder the folder they are numbered in, when the emitter knows it (a
     *   search result, the opened message); otherwise each row's own
     * @returns {void}
     */
    archiveEmails(emailIdsToArchive = [], folder = null) {
      // Group BEFORE hiding the rows — same reason as deleteEmails above.
      const groups = this.byOwnFolder(emailIdsToArchive, folder);
      this.archivedEmailIds.push(...this.removalEntries(groups));
      groups.forEach(([folder, ids]) =>
        this.$emailConnectorMailBoxService.archiveEmails(ids, folder)
          .then(archiveResult => this.alertOnActionFailures(archiveResult.failedArchives ?? 0, 'archive'))
          .catch(() => this.alertOnActionFailures(ids.length, 'archive'))
          .finally(() => this.rereadSuggestionsIfListed()));
    },
    /**
     * Moves messages into one of the user's own folders, one request per folder they
     * are listed in. Optimistic in both folders: the rows leave the listing at once,
     * and the destination shows them at once too (rememberMovedRows) -- the server
     * re-reads it in the background (EXO-89966) and lists them under the UIDs the COPY
     * gave them, at which point the server's rows take over. Until EXO-89966 the
     * destination listed nothing until its next scheduled check, so a message filed
     * and looked for right away was not there.
     *
     * Honesty first, as for the Undo: a request the server could not honour, in whole
     * or in part, takes its remembered rows out of the destination BEFORE the error
     * toast, because the server says how many did not move, not which, and a row kept
     * on a guess would be this drawer showing a message in a folder it never reached.
     * The ones that did move are listed once the destination's re-read lands.
     *
     * The one action here that says something on success -- see offerUndoMove for why
     * it is the one, and why only when every request succeeded: a batch that failed in
     * part is the error toast's alone. The server put the failed rows back, and an Undo
     * covering "the ones that moved" would be this drawer guessing which those are.
     *
     * @param {Array<Number>} emailIdsToMove the IMAP UIDs to move
     * @param {String} target the destination's key (CUSTOM:<id>, INBOX or ARCHIVE)
     * @param {String} sourceFolder the folder they are numbered in, when the picker knows it
     * @returns {Promise} resolving once every request has answered
     */
    moveEmails(emailIdsToMove = [], target, sourceFolder = null) {
      if (!target) {
        return Promise.resolve();
      }
      // Group BEFORE hiding the rows — same reason as deleteEmails above.
      const groups = this.byOwnFolder(emailIdsToMove, sourceFolder);
      // The undo's addresses, taken now for the same reason: it names the messages by
      // Message-ID, the one thing they keep across a move (the COPY renumbers the UID),
      // and the row is the only place this drawer can read it from.
      const undoGroups = groups.map(([folder, ids]) => ({
        folder,
        mailHeaderIds: ids.map(id => this.rowOfEmail(id, folder)?.mailHeaderId || null),
        // The rows themselves, for the Undo to put back into the listing at once (see
        // undoMove) -- stamped with their folder, which an inbox row leaves implicit.
        rows: ids.map(id => ({ ...this.rowOfEmail(id, folder), folder })),
      }));
      // The destination's rows, remembered per request so a request the server refused
      // forgets exactly its own.
      const filed = undoGroups.map(group => this.rememberMovedRows(group.rows, target));
      this.movedEmailIds.push(...groups.flatMap(([folder, ids]) => ids.map(id => ({ folder, id }))));
      let partial = false;
      const requests = groups.map(([folder, ids], index) =>
        this.$emailConnectorMailBoxService.moveEmails(ids, folder, target)
          .then(moveResult => moveResult.failedMoves ?? 0, () => ids.length)
          .then(failures => {
            if (failures > 0) {
              this.forgetRefreshPendingRows(filed[index]);
              // The rows the server did not move never left their folder: hiding them
              // there on the guess that they had would be this drawer showing a folder
              // without a message it still holds. The whole group comes back into the
              // listing; the ones that did move leave it again at the next re-read,
              // which no longer lists them.
              this.movedEmailIds = this.movedEmailIds.filter(moved => !(moved.folder === folder && ids.includes(moved.id)));
              partial = partial || failures < ids.length;
            }
            this.alertOnActionFailures(failures, 'move');
            return failures;
          }));
      return Promise.all(requests).then(failures => {
        this.rereadSuggestionsIfListed();
        if (failures.every(count => count === 0)) {
          this.offerUndoMove(undoGroups, target, emailIdsToMove.length);
        }
        // The destination is usually not the folder on screen, and arms its own watch
        // when it is opened (loadEmailBox). It IS on screen when a batch picked from a
        // search across folders was filed into the one being listed -- and then a
        // request honoured in part has messages on their way into the listed folder
        // with no remembered row to wait for: undoMove's case, and its answer, the
        // whole budget.
        if (this.refreshPendingRows.some(row => row.folder === this.currentFolder)) {
          this.watchRefreshPendingRows();
        } else if (partial && target === this.currentFolder) {
          this.watchRefreshPendingRows(true);
        }
      });
    },
    /**
     * Remembers the rows a "Move to..." just filed, as the destination will list them
     * until the server's re-read does: the Undo's snapshot (undoMove), taken for the
     * folder the messages went TO rather than the one they came from, which changes
     * two things about the row.
     *
     * Its UID: a UID numbers a message within ONE folder, so the number the row had in
     * its origin means nothing in the destination and may well be a real row's there --
     * a lookup by it (openEmailDetailContent's guard, rowOfEmail) would answer for the
     * wrong row. It is negated instead: a number no folder holds, that no lookup by the
     * destination's own UIDs can answer with, and that the server would count as one
     * failure rather than refuse the whole request over if it ever reached it.
     *
     * Its conversation: the list groups rows by thread, and a snapshot grouped under a
     * conversation the destination already lists would hand that conversation's row
     * its placeholder UID to act on. It is listed on its own, keyed by its Message-ID,
     * until the server's re-read places the real row.
     *
     * A row with no Message-ID is not remembered at all: nothing could ever recognise
     * the server's row for it (pruneRefreshPendingRows matches by Message-ID), so it
     * would sit inert until its expiry.
     *
     * @param {Array} rows the rows as they were listed, each stamped with its origin folder
     * @param {String} target the destination's key
     * @returns {Array} the remembered rows, for the request's revert
     */
    rememberMovedRows(rows, target) {
      const refreshExpiresAt = Date.now() + REFRESH_WATCH_MAX_MS;
      const remembered = rows
        .filter(row => row.mailHeaderId)
        .map(row => ({
          ...row,
          folder: target,
          mailRemoteId: -Math.abs(row.mailRemoteId),
          threadId: null,
          threadCount: null,
          refreshPending: true,
          refreshExpiresAt,
        }));
      this.refreshPendingRows.push(...remembered);
      return remembered;
    },
    /**
     * The move's toast: "Moved to <folder>" with an Undo. Every other action here says
     * nothing on success (alertOnActionFailures returns on zero), and this one is no
     * reassurance either -- the rows leaving the list already say the move happened.
     * What earns the interruption is the Undo: a misfiled message is otherwise found
     * again in the target folder and moved back by hand. Which is why the toast is not
     * shown when the Undo could not work -- a row with no Message-ID cannot be found
     * again by identity, and a toast whose Undo fails is worse than none -- nor when a
     * group names more Message-IDs than the server accepts in one undo request.
     *
     * @param {Array} undoGroups [{folder, mailHeaderIds}] per folder the rows came from
     * @param {String} target the folder the messages went to
     * @param {Number} count how many messages moved
     * @returns {void}
     */
    offerUndoMove(undoGroups, target, count) {
      if (!count
        || undoGroups.some(group => group.mailHeaderIds.some(id => !id))
        || undoGroups.some(group => group.mailHeaderIds.length > UNDO_MAX_MESSAGE_IDS)) {
        return;
      }
      // An undo takes the mail back OUT of the target: never offered where that is
      // refused -- nothing leaves a shared mailbox's Trash, whatever the letters
      // (EXO-90548, decision 3a), and elsewhere where the letters do not allow it.
      if (this.$emailConnectorMailBoxService.sharedFolderRole(target) === 'TRASH'
          || !this.$emailConnectorMailBoxService.sharedMailboxAllowsMoveOut(target)) {
        return;
      }
      const folderName = this.folderLabelOf(target);
      // Single-shot, and the toast closes on the click. The snackbar does not close
      // itself on a link click (social's Notifications leaves it up for its timeout),
      // and a second Undo would either find the message already gone and report a
      // failure for an undo that worked, or -- while the first is still running --
      // copy the message back a second time: the server looks the message up before
      // either request flags it, so nothing server-side can close that window.
      let undone = false;
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'success',
        alertMessage: count === 1
          ? this.$t('emailConnector.mailBox.list.drawer.move.email.success', { 0: folderName })
          : this.$t('emailConnector.mailBox.list.drawer.move.emails.success', { 0: count, 1: folderName }),
        alertLinkText: this.$t('emailConnector.mailBox.list.drawer.move.undo.label'),
        alertLinkCallback: () => {
          if (undone) {
            return Promise.resolve(null);
          }
          undone = true;
          document.dispatchEvent(new CustomEvent('close-alert-message'));
          return this.undoMove(undoGroups, target);
        },
      }}));
    },
    /**
     * Puts the moved messages back, each group into the folder it came from -- and back
     * into the listing at once, before the server answers: the move's optimistic
     * removal, mirrored. The server answers on the IMAP move-back and re-reads the
     * folder in the background (seconds on a large inbox -- the wait the Undo click
     * itself paid until EXO-89963), so the rows would otherwise show up at some later
     * reload, and an Undo that shows nothing reads as an Undo that did nothing.
     *
     * Honesty over comfort, in both directions. A group the server could not honour, in
     * whole or in part, leaves the listing again and takes the error toast every other
     * action takes: the server says how many did not go back, not which, and a row kept
     * on a guess would be this drawer claiming a move-back the server refused
     * (alertOnActionFailures's reason). The ones that DID go back are listed once the
     * folder's re-read lands -- which is why a PARTLY failed undo polls for its whole
     * budget (refreshWatchUntilDeadline): with no remembered row to wait for, the poll
     * would otherwise end at once and the messages that did go back would sit in the
     * mirror unlisted. And a remembered row is a snapshot: it carries the UID it had
     * before the move, which the server's re-read replaces, so nothing can act on it yet
     * (it renders inert, refreshPending), it gives way to the server's row the moment a
     * reload lists the message again (pruneRefreshPendingRows) -- the watch armed below polls
     * for exactly that -- and it is dropped once the re-read's budget is spent
     * (REFRESH_WATCH_MAX_MS) rather than kept as a row nothing can open.
     *
     * The destination's side of the same honesty: the rows the move had shown there
     * (rememberMovedRows) leave it first, whatever the server then says. An undo it
     * refuses leaves the message in the destination, where that folder's own re-read
     * -- seconds old by now -- has listed it under the server's own row; and which of a
     * group's messages went back is not the drawer's to guess, so none of the group's
     * snapshots may stay on that guess.
     *
     * @param {Array} undoGroups [{folder, mailHeaderIds, rows}] per folder the rows came from
     * @param {String} target the folder the messages are in now
     * @returns {Promise} resolving once every request has answered
     */
    undoMove(undoGroups, target) {
      const leaving = new Set(undoGroups.flatMap(group => group.mailHeaderIds));
      this.forgetRefreshPendingRows(this.refreshPendingRows
        .filter(row => row.folder === target && leaving.has(row.mailHeaderId)));
      const refreshExpiresAt = Date.now() + REFRESH_WATCH_MAX_MS;
      const remembered = undoGroups.map(group => group.rows.map(row => ({ ...row, refreshPending: true, refreshExpiresAt })));
      remembered.forEach(rows => this.refreshPendingRows.push(...rows));
      let partial = false;
      return Promise.all(undoGroups.map((group, index) =>
        this.$emailConnectorMailBoxService.undoMoveEmails(group.mailHeaderIds, target, group.folder)
          .then(undoResult => undoResult.failedUndos ?? 0, () => group.mailHeaderIds.length)
          .then(failures => {
            if (failures > 0) {
              this.forgetRefreshPendingRows(remembered[index]);
              partial = partial || failures < group.mailHeaderIds.length;
            }
            return failures;
          })))
        .then(failures => {
          this.alertOnActionFailures(failures.reduce((sum, count) => sum + count, 0), 'undoMove');
          if (this.refreshPendingRows.length || partial) {
            this.watchRefreshPendingRows(partial);
          }
        })
        // Nothing above should reject; if something did, the toast's callback would
        // leave the rejection unhandled.
        .catch(() => null);
    },
    /**
     * The listed rows with the remembered ones (an Undo's, a move's) merged in, each at
     * its place by date, for the folder being listed -- unless the server already lists
     * the message (same Message-ID), in which case the server's row is the one shown.
     *
     * @param {Array} emails the listed rows, already narrowed by the optimistic removals
     * @returns {Array} the rows to show
     */
    withRefreshPendingRows(emails) {
      const pending = this.refreshPendingRows.filter(row => row.folder === this.currentFolder
        && !emails.some(e => e.mailHeaderId === row.mailHeaderId));
      if (!pending.length) {
        return emails;
      }
      const merged = emails.slice();
      pending.forEach(row => {
        const at = merged.findIndex(e => new Date(e.receivedDate) < new Date(row.receivedDate));
        merged.splice(at < 0 ? merged.length : at, 0, row);
      });
      return merged;
    },
    /**
     * Drops remembered rows: the server refused the undo or the move that put them
     * there, or a reload lists them on its own.
     *
     * @param {Array} rows the rows to forget
     * @returns {void}
     */
    forgetRefreshPendingRows(rows) {
      this.refreshPendingRows = this.refreshPendingRows.filter(row => !rows.includes(row));
    },
    /**
     * Forgets the remembered rows a reload just listed (same folder, same Message-ID)
     * -- from here on the server's row, with the UID the re-read gave it, is the one
     * the listing shows and acts on -- and the ones whose budget is spent without the
     * server listing them: a row nothing can act on is not kept.
     *
     * @returns {void}
     */
    pruneRefreshPendingRows() {
      if (!this.refreshPendingRows.length) {
        return;
      }
      const listed = this.emailBox?.emails || [];
      const now = Date.now();
      this.forgetRefreshPendingRows(this.refreshPendingRows.filter(row => row.refreshExpiresAt <= now
        || (row.folder === this.currentFolder && listed.some(e => e.mailHeaderId === row.mailHeaderId))));
    },
    /**
     * Polls the listing until the server lists the remembered rows of the folder being
     * listed (an Undo's, a move's) -- or, for a partly failed undo, for the whole
     * budget -- and for REFRESH_WATCH_MAX_MS at most, on the post-sync category watch's
     * own interval, not a second timer (see the email-sent listener for why two timers
     * over one listing is one too many). Armed by the Undo itself, and by loadEmailBox
     * when a folder holding remembered rows is opened. Ended by loadEmailBox.
     *
     * @param {Boolean} untilDeadline whether to poll for the whole budget regardless of
     *        the remembered rows
     * @returns {void}
     */
    watchRefreshPendingRows(untilDeadline = false) {
      // Set for a new watch or when the budget is asked for, never OR-ed and never
      // lowered: a later watch armed for the remembered rows alone is not silently a
      // whole-budget one because an earlier undo asked for the budget, and an ordinary
      // move landing inside a running whole-budget watch does not downgrade the watch
      // the undo's returned messages are still waiting on.
      if (untilDeadline || !this.refreshWatchDeadline) {
        this.refreshWatchUntilDeadline = untilDeadline;
      }
      this.refreshWatchDeadline = Date.now() + REFRESH_WATCH_MAX_MS;
      this.refreshWatchListedCount = null;
      this.refreshWatchQuietPolls = 0;
      this.startAutoRefresh();
    },
    /**
     * Stops the polling once nothing needs it any more. The interval has three owners
     * -- a running sync (open() and the synchronize-in-progress listener), the category
     * watch and the remembered-rows watch -- and one of them ending must not cut the
     * others short.
     *
     * @returns {void}
     */
    stopAutoRefreshWhenIdle() {
      if (!this.syncInProgress && !this.categoryWatchDeadline && !this.refreshWatchDeadline) {
        this.stopAutoRefresh();
      }
    },
    /**
     * Switches the drawer to another mailbox (plan 7.3): the user's own, or one shared
     * with them. What narrowed the list -- search, favorite and unread chips, a category
     * view, a selection -- is left behind, as a folder switch leaves it; the listing of
     * the shared INBOX is what stamps the share as in use for the sync (plan 6,
     * EmailDelegationService#touchActivity).
     *
     * @param {Object} entry the switcher entry, null for the user's own mailbox
     * @returns {void}
     */
    onSwitchMailbox(entry) {
      if ((entry?.delegationId || null) === (this.currentSharedMailbox?.delegationId || null)) {
        return;
      }
      this.favoriteOnly = false;
      this.unreadOnly = false;
      this.filtersTouched = true;
      this.clearSearch();
      this.$refs.emailBoxDrawer?.resetFilter?.();
      setCurrentSharedMailbox(entry);
      this.onSwitchFolder(entry ? entry.folderKey : 'INBOX');
    },
    /**
     * Re-reads the switcher's entries; a mailbox the user was in that is no longer
     * among them gives way to their own.
     *
     * @returns {Promise<void>} resolved once done
     */
    async refreshSharedMailboxes() {
      const wasIn = this.currentSharedMailbox;
      await loadSharedMailboxes();
      if (wasIn && !this.currentSharedMailbox && this.emailBoxDrawer) {
        this.onSwitchFolder('INBOX');
      }
    },
    /**
     * After a search of a shared mailbox failed (EXO-90590), asks the switcher's entries
     * whether that mailbox is still shared with the user, as a failed listing does: gone
     * from them while the user is still in one of its folders, the user is taken back to
     * their own mailbox and told why -- whatever search has started since, since the
     * re-read already took the mailbox out of the switcher's state; still there, or left
     * by the user meanwhile, the failure is the caller's to show or to drop.
     *
     * @param {Object} sharedMailbox the switcher entry the search ran in
     * @returns {Promise<Boolean>} true when the user was taken out of that mailbox
     */
    async leftSharedMailboxAfterFailure(sharedMailbox) {
      if (sharedMailbox.delegationId !== this.currentSharedMailbox?.delegationId) {
        return false;
      }
      await loadSharedMailboxes();
      const stillIn = this.currentFolder === sharedMailbox.folderKey
        || (sharedMailbox.folders || []).some(folder => folder.key === this.currentFolder);
      if (sharedMailboxById(sharedMailbox.delegationId) || !stillIn) {
        return false;
      }
      await this.leaveUnavailableSharedMailbox();
      return true;
    },
    /**
     * Leaves a shared mailbox that is no longer among the switcher's entries, for the
     * user's own, and says so.
     *
     * @returns {Promise<void>} resolved once the user's own inbox is listed
     */
    leaveUnavailableSharedMailbox() {
      // A search running in that mailbox ends with it (EXO-90590): its hits are of a
      // mailbox no longer shared, and would be listed in the user's own.
      if (this.searchActive) {
        this.clearSearch();
        this.resetSearchField();
      }
      setCurrentSharedMailbox(null);
      this.alertSharedMailboxGone();
      this.currentFolder = 'INBOX';
      return this.loadEmailBox();
    },
    /**
     * Tells the user that the shared mailbox they were in, or that a link named, is not
     * shared with them any more -- on the platform's toast, which listens on the document.
     *
     * @returns {void}
     */
    alertSharedMailboxGone() {
      document.dispatchEvent(new CustomEvent('alert-message', {detail: {
        alertType: 'warning',
        alertMessage: this.$t('emailConnector.delegation.gone'),
      }}));
    },
    /**
     * Keeps the switcher's unread counts in step with what a listing just brought: the
     * user's own INBOX count from the folder list, or the shared INBOX's from its rows
     * (the listing holds its whole mirror). A favorite-only listing holds a subset and
     * says nothing about either.
     *
     * @param {Object} sharedMailbox the shared mailbox listed, null for the user's own
     * @param {Boolean} favoriteOnly whether the listing was the favorite subset
     * @returns {void}
     */
    countMailboxUnread(sharedMailbox, favoriteOnly) {
      if (favoriteOnly) {
        return;
      }
      if (sharedMailbox) {
        sharedMailbox.unreadCount = (this.emailBox?.emails || []).filter(email => !email.read).length;
      } else {
        this.ownInboxUnread = (this.emailBox?.folders || []).find(folder => folder.key === 'INBOX')?.unreadCount || 0;
      }
    },
    /**
     * Runs an action that takes mail out of its folder -- delete, archive, spam, move --
     * asking first when the folder is a mailbox somebody shared with the user, once per
     * session per mailbox, naming it (plan 7.6). In the user's own mailbox, and in a
     * shared one already confirmed this session, the action runs at once, on this very
     * call: nothing is deferred where nothing is asked.
     *
     * <p>
     * The reader drops a mail on the same delete-email / archive-email this answers, so
     * for a question still open it waits (EmailConnectorMailBoxDrawerListItemDetail) and
     * is told here once the answer is yes -- a Cancel leaves the mail on screen, as it is
     * on the server (EXO-90548).
     *
     * @param {String} folder the folder the messages are numbered in; the listed one when omitted
     * @param {String} action delete, archive, junk or move
     * @param {Function} run the action
     * @param {Array} emails the messages acted on, for the reader
     * @returns {void}
     */
    whenSharedMailboxConfirmed(folder, action, run, emails) {
      const entry = sharedMailboxOfFolder(folder || this.currentFolder);
      if (!entry || isDestructiveActionConfirmed(entry)) {
        run();
        return;
      }
      this.$root.$emit('open-shared-mailbox-confirm-popup', entry, action, confirmed => {
        if (!confirmed) {
          return;
        }
        this.$root.$emit('shared-mailbox-action-confirmed', action, emails, folder);
        run();
      });
    },
    /**
     * A folder's name as the listing shows it, from the descriptors the server listed
     * with the mailbox -- the raw key when it listed no such folder.
     *
     * @param {String} key the folder key
     * @returns {String} the name to show
     */
    folderLabelOf(key) {
      const folder = (this.folders || []).find(candidate => candidate.key === key);
      return folder ? this.$emailConnectorMailBoxService.folderLabel(folder, this.$t.bind(this)) : key;
    },
    /**
     * Reads the listed folder -- with the Favorites subset when that chip is on -- and
     * everything the listing carries (the folder list, the sync status, the webmail).
     * <p>
     * An answer for another listing than the one now wanted -- the user switched folder
     * or toggled Favorites while it was on its way, a poll answered late -- is dropped:
     * it would put that listing's rows under the folder now named (EXO-90415).
     *
     * @returns {Promise<void>} resolved once the listing is applied, or dropped
     */
    async loadEmailBox() {
      const wasSyncing = this.syncInProgress;
      const folder = this.currentFolder;
      const favoriteOnly = this.favoriteOnly;
      // The Scheduled view is no folder the listing serves (EXO-90434), nor the
      // Suggestions view (EXO-90851): their mails come from their own endpoints, read by
      // their lists. What the listing carries besides the rows -- the folders, the sync
      // status, the webmail -- is still wanted, and read with the Drafts, whose rows are
      // then left out.
      const mailboxView = isMailboxView(folder);
      const sharedMailbox = this.currentSharedMailbox;
      let emailBox;
      try {
        emailBox = await this.$emailConnectorMailBoxService.getEmailBox(mailboxView ? 'DRAFTS' : folder, !mailboxView && favoriteOnly);
      } catch (e) {
        if (await this.leftUnavailableSharedMailbox(sharedMailbox)) {
          return;
        }
        throw e;
      }
      if (folder !== this.currentFolder || favoriteOnly !== this.favoriteOnly) {
        return;
      }
      this.emailBox = mailboxView ? { ...emailBox, emails: [] } : emailBox;
      // Which of the user's own mails have a suggestion waiting: the Suggestions view's
      // entry and count in the column (EXO-90851), read at most once a minute. Not in a
      // mailbox somebody shared with the user, where no rule of theirs runs.
      if (!sharedMailbox) {
        refreshWaitingSuggestions();
      }
      this.countMailboxUnread(sharedMailbox, favoriteOnly);
      // The folder list's unread counts are the server's again, the reads made here
      // included.
      this.unreadAdjustments = {};
      this.pruneRefreshPendingRows();
      // A folder opened while rows a "Move to..." filed into it are still on their way:
      // the move happened with another folder on screen, so the watch the Undo arms for
      // itself (undoMove) is armed here, for exactly the reload that lists them.
      if (!this.refreshWatchDeadline && this.refreshPendingRows.some(row => row.folder === this.currentFolder)) {
        this.watchRefreshPendingRows();
      }
      // The folder list, kept on the root for the menus and the move-to picker: they
      // are created on click, deep under this drawer, and read it at that moment. Not
      // reactive, on purpose -- a property added to the root after creation is not --
      // which every reader tolerates: the pickers read it when they open, and the bulk
      // toolbar's computed re-reads it whenever the selection changes. The one case it
      // does not cover, a folder opted in from the settings while a selection is held
      // open, resolves at the next click.
      this.$root.mailFolders = this.folders;
      // And every folder of the mailbox, readable or not, which decides how the picker
      // spells a path (the INBOX rule, EXO-90839).
      this.$root.mailNamespaceFolders = this.namespaceFolders;
      // `emails` is a computed off `emailBox`, so it follows the line above on its own.
      // Assigning to it did nothing except log "computed property was assigned to but it
      // has no setter" on every load, and once per poll while a watch was running.
      this.syncInProgress = !this.emailBox.emailSyncStatus || this.emailBox.emailSyncStatus === 'IN_PROGRESS';
      this.webmailUrl = this.emailBox.webmailUrl;
      this.$root.$emit('refresh-emails', this.emails);
      this.applySyncStatus(wasSyncing);
      this.updateRefreshWatch();
    },
    /**
     * The listing of a shared mailbox has failed: asks the switcher whether the share is
     * still there, rather than guessing from the status -- a share revoked, left or
     * reconciled away has its folder rows deleted, so its listing answers 400
     * emailConnector.folder.unknown rather than a 410. The switcher's entries are the
     * server's word -- ACCEPTED shares with a registered INBOX: the share gone from them,
     * the user goes back to their own mailbox and is told why; still there, the failure
     * is a hiccup, which the caller throws as it would in the user's own mailbox.
     *
     * @param {Object} sharedMailbox the shared mailbox the failed listing was for, or null
     * @returns {Promise<Boolean>} true once the user is back in their own mailbox
     */
    async leftUnavailableSharedMailbox(sharedMailbox) {
      if (!sharedMailbox || sharedMailbox.delegationId !== this.currentSharedMailbox?.delegationId) {
        return false;
      }
      await loadSharedMailboxes();
      if (this.currentSharedMailbox) {
        return false;
      }
      await this.leaveUnavailableSharedMailbox();
      return true;
    },
    /**
     * Applies the sync status a listing brought: a running sync ends any post-sync
     * category watch; a finished one is announced, and watched for its categories when
     * it has just finished under us or a watch armed by one is still running.
     *
     * @param {Boolean} wasSyncing whether a sync was running before the listing
     * @returns {void}
     */
    applySyncStatus(wasSyncing) {
      if (this.syncInProgress) {
        // A new sync started: any previous post-sync watch is over.
        this.categoryWatchDeadline = null;
      } else {
        this.$root.$emit('synchronize-finished');
        // Only when a sync has just finished under us, or a watch armed by one is still
        // running. The watch exists to catch the categories that land in the minute after
        // a sync, so a mailbox that was already synced when the drawer opened has nothing
        // to wait for — and arming it there was the drawer re-requesting the whole mailbox
        // every 2s for up to thirty polls, on every open, to watch a number that could not
        // change. A running sync is polled by its own path (see the synchronize-in-progress
        // listener and open()), so nothing here is what keeps that up to date.
        if (wasSyncing || this.categoryWatchDeadline) {
          this.watchIncomingCategories();
        }
      }
    },
    /**
     * Updates the refresh watch after a listing, and ends it when it has nothing left to
     * wait for.
     *
     * @returns {void}
     */
    updateRefreshWatch() {
      // The watch ends when the listed folder holds no remembered row any more (the
      // server lists the message, or the user moved on to another folder) unless a
      // partly failed undo asked for the whole budget; in any case once the budget is
      // spent; and a whole-budget watch alone also once the listed folder's row count
      // stood still for REFRESH_WATCH_QUIET_POLLS polls -- with no remembered row to
      // wait for, a folder that stopped changing has nothing left to show it. The
      // ordinary watch is not cut short that way: its remembered rows are kept for the
      // whole budget, and a watch that gave up before them would leave them on screen
      // with nothing polling. A row of another folder stays remembered until that
      // folder is listed or its own expiry prunes it.
      if (this.refreshWatchDeadline) {
        const listed = this.emailBox?.emails?.length ?? 0;
        this.refreshWatchQuietPolls = listed === this.refreshWatchListedCount ? this.refreshWatchQuietPolls + 1 : 0;
        this.refreshWatchListedCount = listed;
      }
      if (this.refreshWatchDeadline
        && (Date.now() > this.refreshWatchDeadline
          || (this.refreshWatchUntilDeadline && this.refreshWatchQuietPolls >= REFRESH_WATCH_QUIET_POLLS)
          || (!this.refreshWatchUntilDeadline && !this.refreshPendingRows.some(row => row.folder === this.currentFolder)))) {
        this.refreshWatchDeadline = null;
        this.refreshWatchUntilDeadline = false;
        this.refreshWatchListedCount = null;
        this.refreshWatchQuietPolls = 0;
        this.stopAutoRefreshWhenIdle();
      }
    },
    /**
     * A category was assigned or removed -- from the reader's category bar, or by a drop
     * on the folder column: patches the matching rows the list holds, so the categories
     * filter reflects it live. Only the rows of the folder the UIDs are numbered in, when
     * the emitter names it (EXO-90421): the same UID elsewhere is another message.
     *
     * @param {Object} update {mailRemoteIds, categoryId, assign, folder}
     * @returns {void}
     */
    onCategoriesUpdated({ mailRemoteIds, categoryId, assign, folder }) {
      const targetIds = new Set(mailRemoteIds || []);
      (this.emailBox?.emails || []).forEach(email => {
        if (!targetIds.has(email.mailRemoteId) || (folder && (email.folder || 'INBOX') !== folder)) {
          return;
        }
        const current = email.categoryIds || [];
        this.$set(email, 'categoryIds', assign
          ? Array.from(new Set([...current, categoryId]))
          : current.filter(id => id !== categoryId));
      });
    },
    /**
     * Lists another folder -- from the 3-dots menu, or from the full-screen folder
     * column -- and reloads.
     * <p>
     * In full screen the reader leaves the previous folder's mail and opens the new
     * folder's first one once it is listed, as expanding does (EXO-90415, reusing
     * EXO-90414's automatic opening: read only if the user stays on it), and the focus
     * goes to its row so the arrow keys walk the new list at once.
     *
     * @param {String} folder the folder key
     * @returns {void}
     */
    onSwitchFolder(folder) {
      // Selecting a folder always leaves the category view — that is the way
      // back from one, so it works even for the folder already listed.
      if (this.categoryViewId) {
        this.filtersTouched = true;
        this.categoryViewId = null;
      }
      if (folder === this.currentFolder) {
        return;
      }
      this.currentFolder = folder;
      this.cancelSelectMode();
      // The search follows the folder chosen, the advanced search's own included.
      this.followFolderSwitch();
      // A folder with no search -- the Scheduled view (EXO-90434), a shared mailbox's
      // Trash or Spam (EXO-90590) -- ends a running one with the switch, its field too,
      // or its results would stand in for that folder's list.
      if (!this.isFolderSearchable(folder) && this.searchActive) {
        this.clearSearch();
        this.resetSearchField();
      }
      if (this.expanded) {
        this.pinnedEmail = false;
        this.selectEmailPlaceHolder = true;
      }
      this.loading = true;
      const folderLoad = ++this.folderLoads;
      this.folderLoading = true;
      this.loadEmailBox().finally(() => {
        this.loading = false;
        // A later switch owns the flag, the search and the opening: a superseded one
        // answering last must not open its folder's mail in the folder now listed.
        if (folderLoad !== this.folderLoads) {
          return;
        }
        this.folderLoading = false;
        // A running search follows the folder: local matches recompute from the
        // new list, and the server search re-runs scoped to the new folder.
        if (this.searchActive) {
          this.runSearchArms();
        }
        this.openFirstAfterNavigation();
      });
    },
    /**
     * After a move to another folder or view in full screen, opens the first mail of
     * the list when the reader shows none, and gives the focus to the row of the mail
     * the reader then shows -- the one it kept (a view still listing it, a view left
     * for the folder holding it), or the first one it opens.
     * <p>
     * The focus matters as much as the opening: the folder column is a listbox, where
     * the arrow keys are not the list's (listNavigationMixin leaves keys inside one
     * alone), so the focus left on the entry just clicked would make the arrows do
     * nothing until the user clicked in the list.
     *
     * @returns {void}
     */
    openFirstAfterNavigation() {
      // Not while another folder is loading: the list is still the previous folder's,
      // and its first mail would open -- and be read two seconds later -- in the folder
      // the user just left. The folder switch calls this again once the new list is in.
      // Only that load: a chip's reload, or a mail opening, keeps the folder listed, and
      // nothing would call this again after them.
      // Nor while a category view opened is not expanded yet: the list is not narrowed
      // to it, and its first mail may not be the category's. The expansion calls this
      // again once it lands -- after the folder's load, a category picked on a view
      // switching to the inbox (EXO-90885).
      if (!this.expanded || !this.emailBoxDrawer || this.folderLoading
          || (this.categoryViewId && !this.selectedCategoryIds.includes(this.categoryViewId))) {
        return;
      }
      const showingEmail = this.email && !this.selectEmailPlaceHolder;
      this.autoSelectFirstEmail();
      const rows = this.navigationEntriesOf(this.navigationEmails);
      const kept = showingEmail ? rows[threadIndexOf(rows, this.email)] : null;
      // A kept mail the list does not hold (one pinned from outside) leaves the focus to
      // the first row: the arrows walk the list from its top, the reader keeps the mail.
      const focused = kept || (this.searchActive ? rows[0] : firstOpenableThread(rows));
      if (focused) {
        this.revealThreadRow(focused.threadId);
      }
    },
    /**
     * Shows a sender's brand logo the server just found (EXO-90909) on every row and
     * in the reader, in place: the addresses of that domain answered none are asked
     * again, each page for its own URL.
     *
     * @param {CustomEvent} event the push, {detail: {message: {domain}}}
     * @returns {void}
     */
    onSenderLogoFound(event) {
      refreshSenderDomain(event?.detail?.message?.domain);
    },
    /**
     * Shows the brand logos of rows the server found to pass DMARC after they were
     * listed (EXO-90909): their verdict was filled in from the mail server's header.
     *
     * @param {CustomEvent} event the push, {detail: {message: {ids, addresses}}}
     * @returns {void}
     */
    onSenderRowsVerified(event) {
      markSenderRowsVerified(event?.detail?.message?.ids, event?.detail?.message?.addresses);
    },
    /**
     * The unread badge moved on the server (EXO-90628): the synchronization brought new
     * mail, or a message was read, deleted or archived from another client. Nothing else
     * tells an open mailbox: the listing is read on open, after the drawer's own actions
     * and by the polls the drawer itself starts, so a mail the server found on its own
     * stayed off screen until a manual refresh -- in every layout, narrow or full
     * screen, stuck or not, and in the detached tab. The badge push reaches the page as
     * a document event (the subscription made at creation), and this re-reads the
     * listing on it: the rows and the folder counts follow together. Coalesced with the
     * folders re-read (reloadListing): one in flight, at most one to follow, whatever
     * burst the server sends. A listing that fails keeps the listed folder: the push says
     * nothing about folders, and a passing error must not send the user to the inbox.
     * <p>
     * The push is the unread badge's. The synchronization sends it when the inbox's
     * unread count moved -- not for a mail synchronized into another folder, one
     * arriving already read, or a cycle whose arrivals and reads cancel out: those still
     * wait for the next re-read. The server also sends it after this page's own reads;
     * its deletes, archives, junk and moves; an undo; the inbox re-read that follows a
     * move into it, an undo or a restore; and, for a user who limited notifications to
     * categories, a category linked or unlinked: each costs one more listing read,
     * coalesced; the listing stays correct.
     * <p>
     * A row the listing did not hold before is new mail, and the categoriser writes its
     * categories in the minute after the sync: the category watch is armed for it, as
     * loadEmailBox arms it after a sync the drawer watched itself, so the mail reaches the
     * Important view without a refresh. Not when a watch already runs (loadEmailBox
     * counted this listing for it), nor when the rows compared are not the same view's
     * -- a listing still on its way when the push came (the drawer opening, a folder
     * switch, a message being pulled), a folder or Favorites switch meanwhile. The
     * re-read itself is never skipped: a push during such a load is the sync that ended
     * while the load was on its way, and its mail is exactly what that load may miss. A
     * push with no new row -- a read acknowledged, a delete -- arms nothing: the polls
     * would watch a number that cannot change.
     *
     * @param {CustomEvent} event the push, {detail: {message: {badgeName}}}
     * @returns {Promise<void>} resolved once the listing is re-read, or at once when the
     *          push is another badge's or the mailbox is closed
     */
    async onUnreadBadgeUpdated(event) {
      if (event?.detail?.message?.badgeName !== EMAIL_UNREAD_BADGE || !this.emailBoxDrawer) {
        return;
      }
      const folder = this.currentFolder;
      const favoriteOnly = this.favoriteOnly;
      const comparable = !this.loading;
      const watching = !!this.categoryWatchDeadline;
      const listedBefore = new Set(this.listedRowKeys());
      await this.reloadListing(false);
      // Both the watch that ran before the push and the one a coalesced push just armed
      // are left alone: a second call would count a poll that never ran.
      if (this.emailBoxDrawer && comparable && !watching && !this.categoryWatchDeadline
          && this.currentFolder === folder && this.favoriteOnly === favoriteOnly
          && this.listedRowKeys().some(key => !listedBefore.has(key))) {
        this.watchIncomingCategories();
      }
    },
    /**
     * The rows the listing holds, keyed by folder and UID: a UID only numbers a message
     * within its folder (EXO-90416), so the folder is part of a row's identity.
     *
     * @returns {Array<String>} the keys, "folder:uid"
     */
    listedRowKeys() {
      return (this.emailBox?.emails || []).map(email => `${email.folder || this.currentFolder}:${email.mailRemoteId}`);
    },
    /**
     * Re-reads the folder list after the settings' folders drawer changed it
     * (EXO-90415), so the column and the menu show it at once. A listed folder that is
     * gone -- deleted, opted out, missing on the server, or refused by the listing --
     * gives way to the inbox. Coalesced (reloadListing).
     *
     * @returns {Promise<void>} resolved once the list is re-read
     */
    onFoldersChanged() {
      return this.reloadListing(true);
    },
    /**
     * Re-reads the whole listing -- for the folders drawer (onFoldersChanged) and for the
     * badge push (onUnreadBadgeUpdated, EXO-90628) -- one re-read in flight, at most one
     * to follow. The follow-up gives way to the inbox on a failed listing when any of the
     * re-reads it stands for asked to.
     *
     * @param {Boolean} inboxOnFailure whether a listing that fails gives way to the inbox
     *        -- the folders drawer's re-read, whose listed folder may be gone; not the
     *        badge push's, which says nothing about folders
     * @returns {Promise<void>} resolved once the listing is re-read
     */
    reloadListing(inboxOnFailure) {
      if (!this.emailBoxDrawer) {
        return Promise.resolve();
      }
      // One re-read at a time, and at most one more for whatever changed meanwhile: an
      // opt-in switched, a delete, then the close each say so, and each used to cost a
      // whole listing, racing the others.
      if (this.foldersReload) {
        this.foldersReloadAgain = true;
        this.foldersReloadInboxOnFailure = this.foldersReloadInboxOnFailure || inboxOnFailure;
        return this.foldersReload;
      }
      this.foldersReload = this.reloadFolders(inboxOnFailure).finally(() => {
        this.foldersReload = null;
        if (this.foldersReloadAgain) {
          this.foldersReloadAgain = false;
          const again = this.foldersReloadInboxOnFailure;
          this.foldersReloadInboxOnFailure = false;
          return this.reloadListing(again);
        }
      });
      return this.foldersReload;
    },
    /**
     * The re-read behind reloadListing: the listing again, and the inbox when the listed
     * folder is gone -- listed no more, or refused by a listing that failed when the
     * caller reads a failure that way.
     *
     * @param {Boolean} inboxOnFailure whether a listing that fails gives way to the inbox
     * @returns {Promise<void>} resolved once done
     */
    async reloadFolders(inboxOnFailure) {
      let listed = true;
      try {
        await this.loadEmailBox();
      } catch (e) {
        listed = false;
      }
      // A folder now kept only as a label (no right to read it) is gone as well: it can
      // no longer be listed.
      if (this.currentFolder !== 'INBOX'
          && (listed ? !this.availableFolders.some(folder => folder.key === this.currentFolder && folder.readable !== false) : inboxOnFailure)) {
        this.onSwitchFolder('INBOX');
      }
    },
    /**
     * Folds the folder column to an icon rail, or unfolds it, and remembers the choice
     * in this browser for the next full screen.
     *
     * @returns {void}
     */
    toggleNavigationRail() {
      this.navigationRail = !this.navigationRail;
      try {
        window.localStorage.setItem(NAVIGATION_RAIL_STORAGE_KEY, String(this.navigationRail));
      } catch (e) {
        // No storage: the choice holds until the page is left.
      }
    },
    startAutoRefresh() {
      if (this.refreshInterval) {
        return;
      }
      this.isRefreshing = false;
      this.refreshInterval = setInterval(async () => {
        if (this.isRefreshing) {
          return;
        }
        this.isRefreshing = true;
        try {
          await this.loadEmailBox();
        } finally {
          this.isRefreshing = false;
        }
      }, 2000); 
    },
    // AI categorization only starts once the sync reports it is done, and then keeps writing
    // categories for a while. Stopping the refresh the moment the sync finishes left the user
    // staring at an uncategorized list until they reloaded the page by hand. So keep polling
    // past the end of the sync, and stop as soon as nothing new lands rather than on a timer
    // alone — a mailbox with categorization switched off must not poll for minutes.
    watchIncomingCategories() {
      if (!this.categoryWatchDeadline) {
        this.categoryWatchDeadline = Date.now() + CATEGORY_WATCH_MAX_MS;
        this.lastCategoryCount = this.countAppliedCategories();
        this.stableCategoryPolls = 0;
        this.startAutoRefresh();
        return;
      }
      const count = this.countAppliedCategories();
      this.stableCategoryPolls = count === this.lastCategoryCount ? this.stableCategoryPolls + 1 : 0;
      this.lastCategoryCount = count;
      if (this.stableCategoryPolls >= CATEGORY_WATCH_QUIET_POLLS || Date.now() > this.categoryWatchDeadline) {
        this.categoryWatchDeadline = null;
        this.stopAutoRefreshWhenIdle();
      }
    },
    // How many categories are applied across the listed emails; its only use is to notice
    // that categorization has stopped changing anything.
    countAppliedCategories() {
      return (this.emailBox?.emails || []).reduce((total, email) => total + (email.categoryIds || []).length, 0);
    },
    stopAutoRefresh() {
      if (this.refreshInterval) {
        clearInterval(this.refreshInterval);
        this.refreshInterval = null;
      }
    },
    cancelSelectMode() {
      this.selectMode = false;
      this.selectedEmails = [];
    },
    /**
     * Follows the drawer between its narrow and full-screen layouts.
     * <p>
     * Full screen opens on a mail rather than on the "select an email" placeholder
     * (EXO-90414): the one already open when there is one, otherwise the first of the
     * list on screen (autoSelectFirstEmail). The placeholder is still set at once, so
     * the reader never renders with nothing to read during the layout's transition.
     * The drawer's width follows at once too (layoutExpanded, EXO-90415).
     * <p>
     * The mail being read survives the switch both ways (EXO-90717): full screen
     * scrolls its list to that mail's row, and going back to the drawer hands the mail
     * to the mail drawer, the narrow reader, with the list one step back
     * (handEmailBackToMailDrawer) -- as when the mail was opened in the drawer.
     *
     * @param {Boolean} expanded whether the drawer is now full screen
     * @returns {void}
     */
    updateExpand(expanded) {
      this.layoutExpanded = expanded;
      if (expanded) {
        this.ensureCategorySubtrees();
      }
      window.setTimeout(() => {
        this.expanded = expanded;
        if (expanded) {
          const openedBefore = this.email && !this.selectEmailPlaceHolder;
          this.autoSelectFirstEmail();
          if (openedBefore) {
            this.$nextTick(() => this.revealOpenedEmailRow());
          }
        } else {
          this.autoSelectPending = false;
          this.handEmailBackToMailDrawer();
        }
      }, 200);
      if (expanded) {
        if (!this.email) {
          this.selectEmailPlaceHolder = true;
        }
      }
    },
    /**
     * The key of the list row holding the mail the reader shows -- a conversation's
     * thread id, or a search hit's folder:UID while a search runs -- or null when the
     * list on screen does not hold it.
     *
     * @returns {String} the row's key, or null
     */
    openedEmailRowKey() {
      const entries = this.navigationEntriesOf(this.navigationEmails);
      const index = threadIndexOf(entries, this.email);
      return index >= 0 ? String(entries[index].threadId) : null;
    },
    /**
     * Scrolls the full-screen list to the row of the mail the reader shows, the way the
     * narrow list was left when that mail was opened there (EXO-90717).
     *
     * @returns {void}
     */
    revealOpenedEmailRow() {
      if (!this.expanded || !this.email || this.selectEmailPlaceHolder) {
        return;
      }
      const key = this.openedEmailRowKey();
      if (key) {
        this.revealThreadRow(key);
      }
    },
    /**
     * Going back from full screen to the drawer keeps the mail being read open
     * (EXO-90717): it is handed to the mail drawer, the narrow reader, as it is -- a
     * full copy is not fetched, read or counted again -- with the list it belongs to,
     * the folder it is numbered in, and whether that list is a search's or does not
     * hold it (a pinned mail, a Scheduled view's), so the mail drawer does not take it
     * back to the placeholder on the next refresh. Its row is where the list comes back
     * to once the mail drawer closes (rowToRefocus), as after an opening in the drawer.
     * <p>
     * Nothing is handed back with no mail open, the placeholder up, a multi-selection
     * running, or the drawer closing (close has already emptied the reader): the list
     * shows as it did.
     *
     * @returns {void}
     */
    handEmailBackToMailDrawer() {
      const email = this.email;
      if (!this.emailBoxDrawer || !email || this.selectEmailPlaceHolder || this.selectMode) {
        return;
      }
      const scheduled = !!email.scheduledRow;
      const detachedFromList = this.searchActive || this.pinnedEmail || scheduled;
      let emails = this.emails;
      if (this.searchActive) {
        emails = this.mergedSearchResults;
      } else if (scheduled) {
        emails = [email];
      } else if (this.suggestionsView) {
        // The view's rows, which the mail drawer reads the conversation's thread id
        // off, as the full-screen reader did (EXO-90875).
        emails = this.suggestionMails;
      }
      const threadKey = !this.searchActive && !scheduled && this.openedEmailRowKey();
      this.rowToRefocus = threadKey
        ? { threadKey, index: threadRows(this.emails).findIndex(thread => String(thread.threadId) === threadKey) }
        : null;
      // The reader of this drawer is gone: whatever it was still loading or waiting on
      // belongs to the mail drawer from now on.
      this.supersedeEmailRequest();
      this.readerLoading = false;
      this.readerPartial = false;
      this.pinnedEmail = false;
      this.email = null;
      this.threadContext = null;
      this.$root.$emit('collapse-mail-box-on-email', {
        email,
        folder: email.folder || 'INBOX',
        emails,
        detachedFromList,
        syncInProgress: this.syncInProgress,
        webmailUrl: this.webmailUrl,
      });
    },
    /**
     * Opens the first mail of the list on screen in the full-screen reader, when the
     * reader has nothing to show: the folder's first conversation (with its filters and
     * view applied, as listed), the first search hit while a search is running, or the
     * Suggestions view's first mail while it is listed (EXO-90875).
     * <p>
     * A mail already open stays open, and so does a multi-selection. A list still on
     * its way -- the drawer's own load, a synchronization filling an empty mailbox, a
     * search whose hits have not landed -- is waited for, and its first mail opened
     * when it arrives unless the user opened one meanwhile (every opening clears the
     * wait). A list that turns out empty keeps the placeholder.
     *
     * @returns {void}
     */
    autoSelectFirstEmail() {
      this.autoSelectPending = false;
      // A mail still held while the reader shows the placeholder is no longer on
      // screen -- it left the list while the drawer was narrow, say -- and counts as
      // nothing selected.
      const showingEmail = this.email && !this.selectEmailPlaceHolder;
      if (!this.expanded || showingEmail || this.selectMode || this.syncBlocked || !this.emailBoxDrawer) {
        return;
      }
      if (this.searchActive) {
        const firstResult = this.mergedSearchResults[0];
        if (firstResult) {
          this.openAutomatically(firstResult);
        } else {
          this.autoSelectPending = this.searchServerRunning;
        }
        return;
      }
      // The Suggestions view's first mail, as a folder's first conversation
      // (EXO-90875): waited for while the view reads what waits.
      if (this.suggestionsView) {
        const firstMail = firstOpenableThread(searchRows(this.suggestionMails));
        if (firstMail) {
          this.openAutomatically(firstMail.latest);
        } else {
          this.autoSelectPending = this.loading || this.suggestionsLoading;
        }
        return;
      }
      const firstThread = firstOpenableThread(threadRows(this.emails));
      if (firstThread) {
        this.openAutomatically(firstThread.latest);
      } else {
        this.autoSelectPending = this.loading || !this.emailBox || this.syncInProgress;
      }
    },
    /**
     * Opens a listed message -- a search hit while a search runs, a mail of the
     * Suggestions view while it is listed -- in the full-screen reader and lights its
     * row, as a click on the row does (see the list item's
     * openDetail). An automatic opening (options.automatic) leaves its read to
     * listNavigationMixin.
     *
     * @param {Object} row the listed message, or the search hit
     * @param {Object} options {automatic}: whether the user did not ask for this mail
     * @returns {Promise} resolved once the message is on screen
     */
    openListedEmail(row, options = {}) {
      if (this.searchActive) {
        return this.openSearchResult(row, options);
      }
      // A mail of the Suggestions view, as a click on its row opens it (EXO-90875).
      if (this.suggestionsView) {
        return this.openSuggestedEmail(row, options);
      }
      this.$root.$emit('set-opened', row.mailRemoteId);
      return Promise.resolve(this.openEmailDetailContent(row.mailRemoteId, row.folder || 'INBOX', options)).catch(() => null);
    },
    /**
     * The list on screen, for the arrow keys to reveal and focus a row in.
     *
     * @returns {Object} the list content component of the current layout, or null
     */
    navigationList() {
      if (this.searchActive) {
        return (this.expanded ? this.$refs.expandedSearchResults : this.$refs.searchResults) || null;
      }
      if (this.suggestionsView) {
        return (this.expanded ? this.$refs.expandedSuggestionsList : this.$refs.suggestionsList) || null;
      }
      return (this.expanded ? this.$refs.expandedListContent : this.$refs.listContent) || null;
    },
    /**
     * The drawer, for listNavigationMixin to tell whether it is the one on top.
     * <p>
     * The exo-drawer INSIDE the pinneable-drawer wrapper the ref points at: that inner
     * drawer is the one exo-drawer pushes into `eXo.openedDrawers`, never the wrapper
     * (EXO-90577: compared with the wrapper, the mailbox never saw itself on top, and
     * the arrow keys did nothing in the drawer). Not a walk up the stack top's parents
     * either: a drawer the mailbox opens over itself -- the composer, the folder picker
     * -- may sit inside the mailbox's own component tree, and must keep the keys.
     * Falls back to the ref itself where it is a plain exo-drawer. Depends on the
     * `ref="drawer"` social's PinneableDrawer.vue puts on its exo-drawer: renamed, the
     * fallback would silently bring the bug back.
     *
     * @returns {Object} the exo-drawer registered in `eXo.openedDrawers` when open
     */
    navigationDrawer() {
      const drawer = this.$refs.emailBoxDrawer;
      return drawer?.$refs?.drawer || drawer;
    },
    /**
     * What every action that takes messages out of the listing does here (delete,
     * archive, spam and not-spam, move, restore and purge from the Trash): the action
     * itself, then the reader stops showing what is no longer listed and a running
     * selection ends. In full screen the reader then moves on to the conversation that
     * took the opened one's place -- the search hit, while a search runs -- (EXO-90414,
     * openNextAfterRemoval) -- the placeholder is what is left only when the list has
     * nothing else to open. That opening is automatic: read once the user stays on it.
     * <p>
     * The listing is read before the action because the action is what changes it.
     * An Undo of a move changes nothing here: the rows it puts back are inert until the
     * server lists them again, and the reader stays on the mail it moved on to, which
     * is still listed.
     *
     * @param {Array<Number>} emails the IMAP UIDs the action applies to
     * @param {Function} action runs the action
     * @param {String} folder the folder the ids are numbered in, when the emitter knows it
     * @returns {void}
     */
    applyListAction(emails, action, folder = null) {
      const listedBefore = this.navigationEmails;
      action();
      if (!this.emailBoxDrawer || this.$root.isDetailDrawerActive) {
        return;
      }
      this.selectEmailPlaceHolder = this.canDisplaySelectEmailPlaceHolder(emails);
      if (this.selectMode) {
        this.cancelSelectMode();
      }
      if (!this.pinnedEmail) {
        this.openNextAfterRemoval(emails, listedBefore, folder);
      }
    },
  }
};
</script>