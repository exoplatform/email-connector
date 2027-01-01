/*
 * Copyright (C) 2025 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

// Scheduled send (EXO-90434), reached like everything else here through
// this.$emailConnectorMailBoxService.
export * from './EmailConnectorScheduledSendService.js';
// Read receipts (EXO-90435), reached the same way.
export * from './EmailConnectorReadReceiptService.js';
// Calendar invitations in mail (EXO-90840), reached the same way.
export * from './EmailConnectorInvitationService.js';
// The mailboxes shared with the user, and what their rights let the interface offer.
export * from './EmailConnectorSharedMailboxes.js';
import { inboxOnlyShareOf, isSharedMailboxFolder, sharedFolderRole, sharedMailboxAllows, sharedMailboxAllowsMoveOut, sharedMailboxCanFileInto, sharedMailboxOfFolder } from './EmailConnectorSharedMailboxes.js';
import { refusal } from './EmailConnectorScheduledSendService.js';
import { folderPathLabel } from './EmailConnectorFolderTree.js';

const presentation = {
  class: 'fas fa-file-powerpoint',
  color: '#CB4B32',
};
const sheet = {
  class: 'fas fa-file-excel',
  color: '#217345',
};
const word = {
  class: 'fas fa-file-word',
  color: '#2A5699',
};
const image = {
  class: 'fas fa-file-image',
  color: '#999999',
};
const video = {
  class: 'fas fa-file-video',
  color: '#79577A',
};
const audio = {
  class: 'fas fa-file-audio',
  color: '#79577A',
};
const archive = {
  class: 'fas fa-file-archive',
  color: '#717272',
};
const code = {
  class: 'fas fa-file-code',
  color: '#6cf500',
};
const pdf = {
  class: 'fas fa-file-pdf',
  color: '#FF0000',
};
const text = {
  class: 'fas fa-file-alt',
  color: '#385989',
};
const illustration = {
  class: 'fas fa-file-contract',
  color: '#E79E24',
};
const file = {
  class: 'fas fa-file',
  color: '#476A9C',
};
const folder = {
  class: 'fas fa-folder',
  color: '#476A9C',
};
const attachmentMapIconsExtensions = new Map([
  ['application/pdf', pdf],
  ['application/vnd.ms-powerpoint', presentation],
  ['application/vnd.openxmlformats-officedocument.presentationml.presentation', presentation],
  ['application/vnd.oasis.opendocument.presentation', presentation],
  ['application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', sheet],
  ['application/vnd.oasis.opendocument.spreadsheet', sheet],
  ['officedocument.spreadsheetml.sheet', sheet],
  ['application/vnd.ms-excel', sheet],
  ['text/csv', sheet],
  ['application/vnd.openxmlformats-officedocument.wordprocessingml.document', word],
  ['application/msword', word],
  ['application/rtf', word],
  ['application/vnd.oasis.opendocument.text', word],
  ['text/plain', text],
  ['image/webp', image],
  ['image/avif', image],
  ['image/bmp', image],
  ['image/gif', image],
  ['image/jpeg', image],
  ['image/png', image],
  ['image/tiff', image],
  ['image/svg+xml', image],
  ['video/x-msvideo', video],
  ['video/mp4', video],
  ['video/mpeg', video],
  ['video/ogg', video],
  ['video/webm', video],
  ['video/3gpp', video],
  ['video/quicktime', video],
  ['audio/mpeg', audio],
  ['audio/ogg', audio],
  ['audio/wav', audio],
  ['application/zip', archive],
  ['application/vnd.rar', archive],
  ['application/rar', archive],
  ['application/x-zip', archive],
  ['application/java-archive', archive],
  ['application/postscript', illustration],
  ['text/html', code],
  ['text/xml', code],
  ['application/xml', code],
  ['text/css', code],
  ['file', file],
  ['folder', folder],
]);
 
// Folders whose messages the interface may only READ.
//
// This list was drawn when every mutating action was resolved against the INBOX
// whatever folder the row came from, so it had to hold back anything not an inbox row.
// That is fixed (EXO-89367): delete, archive and read status now travel with the row's
// own folder and act on that folder's copy, and Sent and Archive are writable exactly
// as the inbox is.
//
// Trash stays, and now for its own reason rather than a technical one. "Delete" there
// would have only one meaning left — destroy — and "archive" would file away something
// the user has already thrown out. Trash has Restore and Delete permanently instead,
// and the backend refuses the ordinary two on it (EmailBoxService#canMoveOutOf) rather
// than trusting this list.
//
// Junk joins it: the ordinary actions are withheld on a quarantined message for the
// same reason, and it has actions of its own instead (see JUNK_ACTION_FOLDERS) — "Not
// spam", and a Delete that files into the Trash like everywhere else (decided with the
// PO: reversible, not Gmail's "delete forever").
//
// One list, asked for in one place: the row menu, the swipe, the reader's toolbar and
// the bulk toolbar all read it, so a folder cannot be read-only in one of them and
// writable in the next.
const READ_ONLY_FOLDERS = ['TRASH', 'JUNK'];

// A shared mailbox's folders of these roles are read-only too, and more so than the
// user's own: nothing leaves its Trash (so no Restore either), its Spam has no "Not spam" (that would file into the user's
// own INBOX, another mailbox), and its Drafts are the owner's unfinished mail, which
// the user's own draft actions must never touch. The server refuses the same
// (EmailBoxService#asRoleFolder, #checkDelegatedMove).
const SHARED_READ_ONLY_ROLES = ['TRASH', 'JUNK', 'DRAFTS'];

/**
 * Whether a folder's messages may only be read, never acted on.
 *
 * @param {String} folder the folder a row carries; blank means INBOX, which is what
 *        every row written before folders existed meant
 * @returns {Boolean} true when no mutating action may be offered on those messages
 */
export function isReadOnlyFolder(folder) {
  return READ_ONLY_FOLDERS.includes(folder || 'INBOX') || SHARED_READ_ONLY_ROLES.includes(sharedFolderRole(folder));
}

// Folders that offer the Trash actions — restore, and delete permanently.
//
// A second list beside READ_ONLY_FOLDERS rather than a hole punched in it, because the
// two say different things about the same folder and both are true at once: none of
// the ORDINARY mail actions means anything on a Trash row, and these two extra ones
// are the only ones that do. Folding them into one flag
// would mean "read-only" quietly coming to mean "read-only except the two writes we
// added", which is how a rule stops being readable.
//
// Read by the row menu, the reader's toolbar and the bulk toolbar — the same three
// places that ask isReadOnlyFolder, so the two answers cannot drift apart.
const TRASH_ACTION_FOLDERS = ['TRASH'];

/**
 * Whether a folder's messages may be restored or permanently deleted.
 *
 * @param {String} folder the folder a row carries; blank means INBOX, which is what
 *        every row written before folders existed meant
 * @returns {Boolean} true when the Trash actions may be offered on those messages
 */
export function hasTrashActions(folder) {
  return TRASH_ACTION_FOLDERS.includes(folder || 'INBOX');
}

// Folders that offer the Junk actions — "Not spam", and a Delete into the Trash.
//
// A third list rather than a second entry in TRASH_ACTION_FOLDERS, because the two
// hidden folders do not offer the same pair: Trash offers restore and destroy, Junk
// offers restore and the ordinary reversible delete. Read by the same three places as
// the two lists above.
const JUNK_ACTION_FOLDERS = ['JUNK'];

/**
 * Whether a folder's messages may be marked as not spam, or deleted out of the spam.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when the Junk actions may be offered on those messages
 */
export function hasJunkActions(folder) {
  if (JUNK_ACTION_FOLDERS.includes(folder || 'INBOX')) {
    return true;
  }
  // A shared mailbox's Spam: its Delete files into that mailbox's
  // own Trash, so it is offered where the letters allow taking mail out and a Trash is
  // shared -- the reversible delete every Spam folder keeps. "Not spam" is not
  // (canRestoreFromJunk): it would file into the user's own INBOX, another mailbox.
  return sharedFolderRole(folder) === 'JUNK' && sharedMailboxAllowsMoveOut(folder) && sharedMailboxCanFileInto(folder, 'TRASH');
}

/**
 * Whether "Not spam" may be offered on a Spam message: in the user's own Spam folder
 * only. Out of a shared mailbox's Spam it would put the owner's mail into the user's
 * own INBOX -- a move between two mailboxes, which the server refuses (EXO-90548).
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when "Not spam" may be offered on those messages
 */
export function canRestoreFromJunk(folder) {
  return (folder || 'INBOX') === 'JUNK';
}

/**
 * Whether a folder holds unsent drafts rather than mail.
 *
 * A fourth answer beside the three lists above, and the reason it is its own: the
 * Drafts folder is neither read-only nor a hidden folder with a pair of actions of its
 * own — it is WRITABLE, and the ordinary mail actions are withheld there all the same,
 * because none of them means anything for a message that was never sent. The server
 * says exactly that and counts every such request as a failure
 * (EmailBoxService#canMoveOutOf), so a client that offers Delete, Archive, "Mark as
 * spam" or "Move to..." on a draft is offering a button that cannot work.
 *
 * Read by the bulk toolbar and the row menu, which is what keeps the one answer in one
 * place: Discard is offered exactly where these four are withheld.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when those rows are drafts
 */
export function isDraftsFolder(folder) {
  return (folder || 'INBOX') === 'DRAFTS';
}

/**
 * Whether a row may be marked as spam: any writable folder's rows, minus the drafts —
 * exactly the rows the delete and archive are offered on.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when "Mark as spam" may be offered on those messages
 */
export function canMarkAsJunk(folder) {
  // In a shared mailbox, only where its owner shares a Spam folder (EXO-90548).
  return canMoveOutOf(folder) && sharedMailboxCanFileInto(folder, 'JUNK');
}

/**
 * Whether a row may be starred: in every folder but the read-only ones (Trash, Spam) and
 * Drafts, where the IMAP \Flagged flag is not pushed. In a folder of a mailbox shared
 * with the user, the star is its owner's too (EXO-90550, Benjamin's decision: the owner's
 * favorites follow), so it also needs w there -- never in a shared Trash, Spam or Drafts,
 * which a delegate only reads.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when the star may be toggled on those messages
 */
export function canStar(folder) {
  if (isReadOnlyFolder(folder) || isDraftsFolder(folder)) {
    return false;
  }
  return !isSharedMailboxFolder(folder) || sharedMailboxAllows(folder, 'star');
}

/**
 * Whether a row may be deleted -- filed into the Trash: where mail may be taken out of
 * its folder (canMoveOutOf), and in a shared mailbox only where its owner shares a Trash
 * the user may file into (EXO-90548). The one answer the row menu, the swipe, the
 * reader's toolbar, the bulk toolbar and a drop on the Trash ask.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when Delete may be offered on those messages
 */
export function canDelete(folder) {
  return canMoveOutOf(folder) && sharedMailboxCanFileInto(folder, 'TRASH');
}

// The folders the server never archives out of (EmailBoxService#canMoveOutOf).
const NOT_ARCHIVABLE_FOLDERS = ['ARCHIVE', 'ALL_MAIL'];

/**
 * Whether a row may be archived: where mail may be taken out of its folder, and in a
 * shared mailbox only where its owner shares an Archive the user may file into -- and
 * never out of an Archive itself, the user's own (EXO-91677) or a shared mailbox's
 * (EXO-90548), nor out of All Mail: a copy into the folder the message is in, which
 * the server refuses (EmailBoxService#canMoveOutOf). A server with no Archive
 * (Stalwart has none by default) offers none, even after the owner extends the share.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when Archive may be offered on those messages
 */
export function canArchive(folder) {
  return canMoveOutOf(folder)
    && !NOT_ARCHIVABLE_FOLDERS.includes(folder || 'INBOX')
    && sharedFolderRole(folder) !== 'ARCHIVE'
    && sharedMailboxCanFileInto(folder, 'ARCHIVE');
}

/**
 * Whether "Move to..." may be offered on a row: where mail may be taken out of its
 * folder and there is somewhere to move it (moveTargets) -- in a shared mailbox, another
 * folder of that mailbox the user may insert into.
 *
 * @param {Array} folders the folder list as the server sent it
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when "Move to..." may be offered
 */
export function canMoveTo(folders, folder) {
  return canMoveOutOf(folder) && moveTargets(folders, folder).length > 0;
}

/**
 * The shared mailbox whose owner shares only the Inbox, for the hint shown where Delete
 * and Archive would be: the user may take mail out of that Inbox, but there is no Trash
 * or Archive of that mailbox to file into until the owner extends the share (EXO-90548).
 *
 * @param {String} folder the folder a row carries
 * @returns {Object} the switcher entry ({ownerFullName, ...}), or null
 */
export function inboxOnlyShareHint(folder) {
  // Only where it is true: the user may take mail out, and neither Delete nor Archive is
  // there to do it.
  return inboxOnlyShareOf(folder, canMoveOutOf(folder) && !canDelete(folder) && !canArchive(folder));
}

/**
 * Whether mail may be taken OUT of a folder -- deleted into the Trash, archived,
 * reported as spam or moved elsewhere: a writable folder's rows, minus the drafts, and
 * in a mailbox somebody shared with the user only what its rights and the phase allow
 * (sharedMailboxAllowsMoveOut). The one answer the row menu, the swipe, the reader's
 * toolbar and the bulk toolbar ask, so no control can offer what another withholds.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when those actions may be offered on those messages
 */
export function canMoveOutOf(folder) {
  return !isReadOnlyFolder(folder) && !isDraftsFolder(folder) && sharedMailboxAllowsMoveOut(folder);
}

/**
 * Whether a folder's read state may be changed from the interface: not in a read-only
 * folder, and in a shared mailbox only with the right that keeps read state, s (plan
 * 7.5) -- the read state of a shared mailbox is its owner's too, so it is a write.
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when read/unread may be offered, and a read pushed
 */
export function canMarkReadIn(folder) {
  return !isReadOnlyFolder(folder) && sharedMailboxAllows(folder, 'markRead');
}

/**
 * The ONE place a folder is turned into words. A built-in folder resolves through the
 * bundle by its key; a custom folder is shown exactly as the user named it, in whatever
 * language, and never goes anywhere near a translation lookup. Every screen that names a
 * folder -- the menu, the title, the move-to picker -- calls this rather than reaching
 * for $t itself, so a user-authored name can never be handed to the bundle as a key.
 *
 * @param {Object} folder the folder as the server lists it ({key, type, displayName, path})
 * @param {Function} translate the component's $t
 * @returns {String} what to show for it
 */
export function folderLabel(folder, translate) {
  if (!folder) {
    return '';
  }
  if (folder.type === 'CUSTOM') {
    const name = folder.displayName || folder.path || '';
    // The mail server's own "Scheduled" folder (Gmail's, Outlook's) is not the view of
    // the mails scheduled here (EXO-90434): it is never touched, and it says whose it
    // is so the two are never read as one.
    return isServerScheduledFolderName(name, translate)
      ? translate('emailConnector.mailBox.list.drawer.folder.custom.serverScheduled', { 0: name })
      : name;
  }
  // A shared mailbox's INBOX is keyed CUSTOM:<id> like a folder of the user's own, and
  // is named like the user's own inbox: whose inbox it is, the header and the band say.
  if (folder.type === SHARED_INBOX_TYPE) {
    return translate('emailConnector.mailBox.list.drawer.folder.inbox');
  }
  // Its other folders (EXO-90548): a role folder under the name the user knows it by --
  // the owner's "Corbeille" is the Trash -- and any other under its own name.
  if (folder.type === SHARED_FOLDER_TYPE) {
    return folder.role ? translate(`emailConnector.mailBox.list.drawer.folder.${folder.role.toLowerCase()}`) : (folder.displayName || '');
  }
  // The view of what assistants propose keeps its key, SUGGESTIONS, and is named « Proposals ».
  if (isSuggestionsView(folder.key)) {
    return translate('emailConnector.mailBox.list.drawer.folder.proposals');
  }
  return translate(`emailConnector.mailBox.list.drawer.folder.${(folder.key || 'INBOX').toLowerCase()}`);
}

/**
 * The type the folder column and the menus list a shared mailbox's INBOX under -- the
 * server's MailFolderView.TYPE_DELEGATED_INBOX.
 */
export const SHARED_INBOX_TYPE = 'DELEGATED_INBOX';

/**
 * The type a shared mailbox's other folders are listed under (EXO-90548) -- the server's
 * MailFolderView.TYPE_DELEGATED.
 */
export const SHARED_FOLDER_TYPE = 'DELEGATED';

/**
 * Whether one of the user's own folders bears the name of the "Scheduled" view: in
 * English, or as the view is called in the user's language.
 *
 * @param {String} name the folder's name, as the mail server gives it
 * @param {Function} translate the component's $t
 * @returns {Boolean} true when the two could be taken for one another
 */
function isServerScheduledFolderName(name, translate) {
  const normalized = (name || '').trim().toLowerCase();
  if (!normalized) {
    return false;
  }
  const viewName = translate(`emailConnector.mailBox.list.drawer.folder.${SCHEDULED_VIEW.toLowerCase()}`);
  return normalized === 'scheduled' || normalized === (viewName || '').trim().toLowerCase();
}

/**
 * The key of the "Scheduled" view (EXO-90434): the drafts waiting to be sent at a date.
 * A view the server lists among the folders, right after Drafts and only when it holds
 * something, but no folder of the mail server: its mails are listed by their own
 * endpoint, never by the folder listing.
 */
export const SCHEDULED_VIEW = 'SCHEDULED';

/**
 * Whether a folder key is the "Scheduled" view.
 *
 * @param {String} folder the folder key
 * @returns {Boolean} true for the view
 */
export function isScheduledView(folder) {
  return folder === SCHEDULED_VIEW;
}

/**
 * The key of the "Suggestions" view (EXO-90851): the user's own mails with a suggestion
 * of an assistant waiting for them. Like the Scheduled view, no folder of the mail
 * server: the drawer adds it to the column after the Scheduled view, only when a
 * suggestion waits, and its mails are listed by their own endpoint.
 */
export const SUGGESTIONS_VIEW = 'SUGGESTIONS';

/**
 * Whether a folder key is the "Suggestions" view.
 *
 * @param {String} folder the folder key
 * @returns {Boolean} true for the view
 */
export function isSuggestionsView(folder) {
  return folder === SUGGESTIONS_VIEW;
}

/**
 * Whether a folder key is one of the mailbox's views -- Scheduled, Suggestions --, listed
 * by an endpoint of its own rather than by the folder listing: no chips, search,
 * selection or drag there.
 *
 * @param {String} folder the folder key
 * @returns {Boolean} true for a view
 */
export function isMailboxView(folder) {
  return isScheduledView(folder) || isSuggestionsView(folder);
}

// The folders the Suggestions view is listed after, in the server's order
// (EmailBoxService#buildFolderViews): it comes right after the Scheduled view, or where
// that view would be.
const BEFORE_SUGGESTIONS_VIEW = ['INBOX', 'SENT', 'ARCHIVE', 'DRAFTS', SCHEDULED_VIEW];

/**
 * The user's own folders with the Suggestions view among them (EXO-90851): right after the
 * Scheduled view, counting the suggestions waiting, while one waits -- or while the view
 * is listed, so the column keeps the entry the user stands on once the last one is
 * decided. The server's list is never changed.
 *
 * @param {Array} folders the folders as the server lists them
 * @param {Number} waiting how many suggestions wait for the user
 * @param {Boolean} listed whether the view is listed
 * @returns {Array} the folders, the view added when it shows
 */
export function withSuggestionsView(folders, waiting, listed) {
  if (!(waiting > 0) && !listed) {
    return folders;
  }
  const view = { key: SUGGESTIONS_VIEW, type: 'BUILT_IN', syncEnabled: true, count: waiting > 0 ? waiting : 0 };
  const index = folders.reduce((last, folder, position) => (BEFORE_SUGGESTIONS_VIEW.includes(folder.key) ? position : last), -1);
  return [...folders.slice(0, index + 1), view, ...folders.slice(index + 1)];
}

// The icon of each built-in folder; a folder of the user's own gets the plain folder.
// Read by the 3-dots menu and the full-screen folder column alike (folderIcon), so the
// two can never show one folder under two icons (EXO-90415).
const BUILT_IN_FOLDER_ICONS = {
  INBOX: 'fa-inbox',
  SENT: 'fa-paper-plane',
  ARCHIVE: 'fa-archive',
  DRAFTS: 'fa-file-alt',
  JUNK: 'fa-ban',
  TRASH: 'fa-trash',
  SCHEDULED: 'fa-clock',
  SUGGESTIONS: 'fa-magic',
};

/**
 * The ONE place a folder is given its icon, as folderLabel is the one place it is given
 * its name: a built-in by its key, a folder of the user's own -- or a built-in this
 * interface has no icon for -- the plain folder.
 *
 * @param {Object} folder the folder as the server lists it ({key, type, ...})
 * @returns {String} the icon class
 */
export function folderIcon(folder) {
  if (folder?.type === SHARED_INBOX_TYPE) {
    return BUILT_IN_FOLDER_ICONS.INBOX;
  }
  if (folder?.type === SHARED_FOLDER_TYPE) {
    return (folder.role && BUILT_IN_FOLDER_ICONS[folder.role]) || 'fa-folder';
  }
  if (!folder || folder.type === 'CUSTOM') {
    return 'fa-folder';
  }
  return BUILT_IN_FOLDER_ICONS[folder.key || 'INBOX'] || 'fa-folder';
}

// The height of the full-screen list's first row -- its quick chips -- and of the
// folder column's first row beside it, so both are centred on one line whatever the
// font size (EXO-90415): the chips row centres its chips in it, the FOLDERS header
// centres its label in it, and as a rail the first entry (a Vuetify dense row, 40 px
// whatever the font) is centred in it by the half of what is left.
export const LIST_TOP_ROW_HEIGHT_PX = 48;

export const DENSE_ROW_HEIGHT_PX = 40;

/** The list's first row height, as CSS. */
export const LIST_TOP_ROW_HEIGHT = `${LIST_TOP_ROW_HEIGHT_PX}px`;

/** What centres a dense row in the list's first row, as CSS: the rail's top padding. */
export const RAIL_TOP_PADDING = `${(LIST_TOP_ROW_HEIGHT_PX - DENSE_ROW_HEIGHT_PX) / 2}px`;

// Above this a count shows as "99+", the platform's convention for a badge (social's
// UserNotificationType writes it inline the same way; there is no shared formatter).
const COUNT_DISPLAY_MAX = 99;

/**
 * A count as the folder column shows it: "99+" past 99, nothing for none. The exact
 * number stays in the entry's accessible name and tooltip.
 *
 * @param {Number} count the count
 * @returns {String} what to show, empty for none
 */
export function formatCount(count) {
  if (!(count > 0)) {
    return '';
  }
  return count > COUNT_DISPLAY_MAX ? `${COUNT_DISPLAY_MAX}+` : String(count);
}

/**
 * The event the narrow 3-dots menu sends when it opens on its categories: their unread
 * counts take the subcategories, which the drawer reads only once something shows them
 * (EXO-90881).
 */
export const CATEGORY_COUNTS_NEEDED_EVENT = 'email-category-counts-needed';

/**
 * The count one folder shows, read from the mailbox's counts by folder (the drawer's
 * folderCounts, which holds the rules: which folders count, unread or total). Read by the
 * full-screen folder column and the narrow 3-dots menu alike, so the two can never show
 * one folder with two counts (EXO-90881).
 *
 * @param {Object} folderCounts the counts by folder key, each {count, unread, attention}
 * @param {String} key the folder's key
 * @returns {Object} {count, unread, attention}: count 0 for none, unread only with a count
 */
export function folderCountOf(folderCounts, key) {
  const counted = folderCounts?.[key];
  const count = counted?.count > 0 ? counted.count : 0;
  return { count, unread: !!(count && counted.unread), attention: !!counted?.attention };
}

/**
 * The unread mail one category shows, read from the drawer's categoryUnreadCounts. Read by
 * the full-screen folder column and the narrow 3-dots menu alike (EXO-90881).
 *
 * @param {Object} categoryUnreadCounts the unread mail by category id
 * @param {Number|String} id the category's id
 * @returns {Number} the count, 0 for none
 */
export function categoryCountOf(categoryUnreadCounts, id) {
  const count = categoryUnreadCounts?.[id];
  return count > 0 ? count : 0;
}

/**
 * An entry's name with its count, as a screen reader and a hover say it: "Inbox, 7
 * unread", "Drafts, 12", and whether one of its mails needs the user. The name alone
 * without a count. Shared by the folder column and the 3-dots menu (EXO-90881).
 *
 * @param {Function} translate the component's $t
 * @param {String} label the entry's name
 * @param {Number} count its count, 0 for none
 * @param {Boolean} unread whether the count is unread mail
 * @param {Boolean} attention whether one of its mails needs the user (EXO-90434)
 * @returns {String} the description
 */
export function countDescription(translate, label, count, unread, attention) {
  const key = unread ? 'emailConnector.mailBox.list.drawer.navigation.unread' : 'emailConnector.mailBox.list.drawer.navigation.total';
  const described = count ? translate(key, { 0: label, 1: count }) : label;
  return attention ? translate('emailConnector.mailBox.list.drawer.navigation.attention', { 0: described }) : described;
}

/**
 * A custom folder's full path, readable: the server's hierarchy separator replaced by
 * a spaced slash ("Customers / Acme"), so a nested folder says where it lives -- without
 * the INBOX every folder lives under on some servers (EmailConnectorFolderTree).
 *
 * @param {Object} folder the folder as the server lists it
 * @param {Array} folders the folders it is listed with, which tell whether INBOX is that namespace
 * @returns {String} the path, or nothing for a built-in
 */
export function folderPath(folder, folders) {
  return folderPathLabel(folder, folders);
}

// Folders the server keeps rows of but lists to nobody: All Mail is a thread-completion
// cache. Nothing is moved out of it or categorized in it (MailFolder.isBrowsable).
const UNLISTED_FOLDERS = ['ALL_MAIL'];

/**
 * Whether a folder is one the server lists, and so acts in: every folder a row can be
 * listed in, but not All Mail, whose rows only complete a conversation (EXO-90421).
 *
 * @param {String} folder the folder a row carries; blank means INBOX
 * @returns {Boolean} true when actions addressed to that folder can be honoured
 */
export function isListedFolder(folder) {
  return !UNLISTED_FOLDERS.includes(folder || 'INBOX');
}

/**
 * The folders a message may be moved INTO from a given folder: the user's own,
 * mirrored and present, minus the folder the message is already in.
 *
 * @param {Array} folders the folder list as the server sent it
 * @param {String} sourceFolder the folder the message is listed in; blank means INBOX
 * @returns {Array} the targets, possibly empty
 */
export function moveTargets(folders, sourceFolder) {
  const source = sourceFolder || 'INBOX';
  // A move never crosses from one mailbox to another (EmailBoxService
  // #checkDelegatedMove): out of a shared mailbox, only that mailbox's own folders the
  // user may insert into -- none in phase 1, which registers its INBOX alone -- and out
  // of the user's own, never a shared mailbox's folder; never a folder the user may only
  // see, kept in the lists as the label its folders nest under.
  const sourceMailbox = sharedMailboxOfFolder(source);
  if (sourceMailbox) {
    return (folders || []).filter(folder => folder.key !== source
                                            && !folder.missing
                                            && folder.readable !== false
                                            && sharedMailboxOfFolder(folder.key)?.delegationId === sourceMailbox.delegationId
                                            && sharedMailboxAllows(folder.key, 'moveTarget'));
  }
  // Inbox and Archive are destinations too, not only the user's own folders: filing a
  // message must be reversible, and a picker that only ever pointed deeper made "Move
  // to..." a one-way trip -- a message put in "Invoices" could never come back.
  // Drafts, Trash, Junk and All Mail are not offered: the first is authored here, the
  // next two have their own actions with their own meaning (Delete, Mark as spam), and
  // the last is a thread-completion cache rather than a place mail lives.
  const builtInTargets = ['INBOX', 'ARCHIVE'];
  return (folders || []).filter(folder => folder.key !== source
                                          && !folder.missing
                                          && !isSharedMailboxFolder(folder.key)
                                          && (builtInTargets.includes(folder.key)
                                              || (folder.type === 'CUSTOM' && folder.syncEnabled)));
}

/**
 * Moves messages into one of the user's own folders -- "Move to...". One request per
 * folder the rows are listed in, the way delete and archive are sent, because the UIDs
 * are numbered within their folder.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs, within `folder`
 * @param {String} folder the folder those ids are numbered in; INBOX when omitted
 * @param {String} target the destination's key (CUSTOM:<id>)
 * @returns {Promise} resolving to {failedMoves}
 */
export function moveEmails(mailRemoteIds, folder, target) {
  const params = new URLSearchParams();
  if (folder && folder !== 'INBOX') {
    params.append('folder', folder);
  }
  params.append('target', target);
  return fetch(`/email-connector/rest/email-box/move?${params}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when moving emails');
    }
    return resp.json();
  });
}

/**
 * Puts moved messages back where they came from -- the Undo the move's toast offers.
 * Addressed by Message-ID rather than by UID: the moved message has a new UID in the
 * folder it landed in that this client never learns, and the one thing it keeps across
 * a move is its identity. One request per folder the messages came from, the way the
 * move went out.
 *
 * @param {Array<String>} mailHeaderIds the Message-IDs of the messages to put back
 * @param {String} folder the folder the move filed them into, where they are now
 * @param {String} originFolder the folder they came from; INBOX when omitted
 * @returns {Promise} resolving to {failedUndos}
 */
export function undoMoveEmails(mailHeaderIds, folder, originFolder) {
  const params = new URLSearchParams();
  params.append('folder', folder);
  if (originFolder && originFolder !== 'INBOX') {
    params.append('target', originFolder);
  }
  return fetch(`/email-connector/rest/email-box/move/undo?${params}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailHeaderIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when undoing a move');
    }
    return resp.json();
  });
}

/**
 * Moves messages to the Junk folder — "Mark as spam". One request per folder the
 * rows are listed in, the way delete and archive are sent, because the UIDs are
 * numbered within their folder.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs, within `folder`
 * @param {String} folder the folder those ids are numbered in; INBOX when omitted
 * @param {Boolean} conversation whether the ids name whole conversations, whose other
 *   messages go to the Junk folder too, from every folder (see actionQuery)
 * @returns {Promise} resolving to {failedJunkMoves}
 */
export function markAsJunk(mailRemoteIds, folder, conversation = false) {
  return fetch(`/email-connector/rest/email-box/junk${actionQuery(folder, conversation)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when marking emails as spam');
    }
    return resp.json();
  });
}

/**
 * Puts quarantined messages back where they came from — "Not spam": the user's own
 * messages to Sent, the others to the inbox (EXO-89942). The answer says which ids
 * went to Sent; the server re-reads both folders right after, so the drawer shows
 * the rows there at once and the re-read takes over (see the Trash restore).
 *
 * @param {Array} mailRemoteIds the IMAP UIDs, within the Junk folder, to put back
 * @returns {Promise} resolving to {failedJunkRestores, restoredToSent}
 */
export function restoreFromJunk(mailRemoteIds) {
  return fetch('/email-connector/rest/email-box/junk/restore', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when marking emails as not spam');
    }
    return resp.json();
  });
}

/**
 * Puts trashed messages back into the inbox.
 *
 * Each message goes back where it came from (EXO-89942): the user's own to Sent, the
 * others to the inbox, and the answer says which ids went to Sent. The backend still
 * does not chase the new UID, but it re-reads the inbox and Sent one second after, so
 * the drawer shows the rows there at once and the re-read's rows take over.
 *
 * @param {Array} mailRemoteIds the IMAP UIDs, within the Trash folder, to put back
 * @returns {Promise} resolving to {failedRestores, restoredToSent}
 */
export function restoreEmails(mailRemoteIds) {
  return fetch('/email-connector/rest/email-box/trash/restore', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when restoring emails');
    }
    return resp.json();
  });
}

/**
 * Removes trashed messages from the mail server for good. There is no undo, and no
 * "empty the trash" beside it — this only ever acts on messages the user named.
 *
 * @param {Array} mailRemoteIds the IMAP UIDs, within the Trash folder, to destroy
 * @returns {Promise} resolving to {failedPurges}
 */
export function purgeEmails(mailRemoteIds) {
  return fetch('/email-connector/rest/email-box/trash', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'DELETE',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when permanently deleting emails');
    }
    return resp.json();
  });
}

export function getEmailBox(folder, favoriteOnly) {
  const params = new URLSearchParams();
  if (folder && folder !== 'INBOX') {
    params.append('folder', folder);
  }
  // The favorite view: same folder listing, restricted server-side to the
  // messages carrying the IMAP \Flagged flag ('favorite').
  if (favoriteOnly) {
    params.append('starred', 'true');
  }
  const query = params.toString() ? `?${params}` : '';
  return fetch(`/email-connector/rest/email-box${query}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    // The drawer polls this while a sync runs and while categories are still being applied.
    // The response carries no cache directives, so the browser is free to serve it from its
    // own cache heuristically — the poll then repeats forever against a stale copy and the
    // list only updates when the user reloads the page by hand.
    cache: 'no-store',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      // The status travels with the error, for whoever needs to tell a refusal from a
      // hiccup.
      const error = new Error('Error when getting email box');
      error.status = resp?.status;
      throw error;
    }
  }).then((box) => {
    // Decorate each listed email with what its conversation looks like from outside
    // the folder on screen: the full cross-folder message total, so the badge shows
    // the whole conversation size (Gmail-style) rather than only the messages the
    // listing happens to hold, whether the conversation carries an unsent draft, and
    // who it is with. All three come from the same server-side summary, decorated by
    // lookup here — the row a draft belongs to is almost never the draft's own row
    // (an inbox listing holds no DRAFTS rows at all), and a DRAFTS listing holds
    // nothing but drafts, so there is nothing in the list itself to read either off.
    // Participants are stamped on every row and read only by draft ones: the server
    // only gathers them for conversations that carry a draft.
    const summaries = box?.threadSummaries || {};
    (box?.emails || []).forEach(email => {
      const summary = summaries[email.threadId];
      email.threadCount = summary?.messageCount;
      email.threadHasDraft = !!summary?.hasDraft;
      email.threadParticipants = summary?.participants || [];
    });
    return box;
  });
}

/**
 * Groups a flat, newest-first email list into conversations (threads). The group key
 * is the server threadId, falling back to the message id then the remote id so rows
 * still render during the one-sync-cycle backfill window when threadId can be null.
 * The input order is preserved, so each thread's first email is its latest and the
 * threads themselves come out ordered by their most recent message.
 *
 * @param {Array} emails the flat email list, newest first
 * @returns {Array} threads, each { threadId, emails, latest, mailRemoteIds, count, unreadCount, hasDraft, participants }
 */
export function groupEmailsByThread(emails) {
  const byKey = new Map();
  (emails || []).forEach(email => {
    const key = email.threadId || email.mailHeaderId || String(email.mailRemoteId);
    let thread = byKey.get(key);
    if (!thread) {
      thread = { threadId: key, emails: [], latest: email, mailRemoteIds: [], count: 0, unreadCount: 0, inboxCount: 0, hasDraft: false, participants: [] };
      byKey.set(key, thread);
    }
    thread.emails.push(email);
    thread.mailRemoteIds.push(email.mailRemoteId);
    thread.inboxCount++;
    // The badge shows the whole conversation total (all folders) that the server stamped
    // on each email; fall back to the inbox count until that arrives. mailRemoteIds /
    // unreadCount stay inbox-scoped since list actions act on the inbox.
    thread.count = email.threadCount || thread.inboxCount;
    // Whether the conversation has a reply the user never sent. Server-stamped like
    // the count and for the same reason — the draft is in DRAFTS, and this listing
    // holds one folder's rows. Accumulated rather than assigned so a row that reached
    // the fallback grouping key (no threadId yet, so no summary either) cannot clear
    // what a sibling row already reported.
    thread.hasDraft = thread.hasDraft || !!email.threadHasDraft;
    // Who the conversation is with, out of the same summary and accumulated for the
    // same reason: a row that fell back to the grouping key carries no summary and
    // must not blank what a sibling row already reported. First non-empty wins —
    // every row of a group shares one threadId and therefore one summary, so there
    // is no second answer to choose between.
    if (!thread.participants.length && email.threadParticipants?.length) {
      thread.participants = email.threadParticipants;
    }
    if (!email.read) {
      thread.unreadCount++;
    }
  });
  return Array.from(byKey.values());
}

/**
 * The message ids one action — started from a list row's ⋮ menu or from the open
 * reader's header toolbar — applies to: every message of the conversation that also
 * sits in the ACTING folder (the row's, or the opened message's own), or the row's own
 * id alone when there is no conversation, or when none of it turns out to be listed in
 * that folder. The single definition of "the messages this action applies to", so the
 * two surfaces cannot again disagree about what a conversation is (EXO-89942).
 *
 * Two thread shapes reach this, and both are handled without either caller having to
 * know: the list row's own grouping ({@link groupEmailsByThread}) is already built
 * from one folder's listing, so every one of its `emails` already sits in the acting
 * folder and the filter below is a no-op for it. The reader's conversation
 * (`EmailConnectorMailBoxDrawerThreadContent`'s `messages`) is deliberately assembled
 * ACROSS folders — a message filed elsewhere still resurfaces in its own conversation
 * — so filtering here is what keeps an action started from the reader from reaching a
 * message the user cannot see in the folder they are acting from; moving it would be a
 * worse bug than the one this fixes.
 *
 * @param {Object} email the row's own message — used alone when there is no thread,
 *   and for its folder (the acting folder) always
 * @param {Object} thread the conversation, carrying its messages as `emails` (the row
 *   menu's shape, from {@link groupEmailsByThread}) or `messages` (the reader's shape);
 *   null/undefined for a lone message
 * @returns {Array<Number>} the IMAP UIDs the action applies to
 */
export function threadIdsInFolder(email, thread) {
  return threadRowsInFolder(email, thread).map(message => message.mailRemoteId);
}

/**
 * The same messages as {@link threadIdsInFolder}, as ROWS rather than as UIDs.
 *
 * The one definition of "the messages this action applies to" lives here, and the ids
 * above are read off it -- because a UID is not the only thing a caller needs of those
 * messages. The SELECTION needs each row's key, which for a draft is derived from its
 * local id and not from a UID it may not have (EXO-90438,
 * `EmailConnectorMailBoxSelection.selectionKey`), and the row menu's Discard needs that
 * local id itself. Reading them off a list of UIDs is what let a collapsed conversation
 * of two drafts discard one of them, and what let every unsent draft answer to one key.
 *
 * @param {Object} email the row's own message -- used alone when there is no thread,
 *   and for its folder (the acting folder) always
 * @param {Object} thread the conversation, in either of the two shapes
 *   {@link threadIdsInFolder} documents; null/undefined for a lone message
 * @returns {Array<Object>} the messages the action applies to, in the acting folder
 */
export function threadRowsInFolder(email, thread) {
  const messages = thread?.emails || thread?.messages;
  if (!messages?.length) {
    return [email];
  }
  const actingFolder = email.folder || 'INBOX';
  const scoped = messages.filter(message => (message.folder || 'INBOX') === actingFolder);
  return scoped.length ? scoped : [email];
}

/**
 * The email categories a user can assign (Important / Invitation / Notification /
 * To review), each { id, name }.
 *
 * @returns {Promise<Array>} the assignable email categories
 */
export function getAvailableEmailCategories() {
  return fetch('/email-connector/rest/email-box/categories/available', {
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    method: 'GET'
  }).then(resp => (resp?.ok ? resp.json() : []));
}

/**
 * Tag the given messages (by IMAP id) with a category — pass a conversation's message
 * ids to categorize the whole thread.
 *
 * @param {Array<Number>} mailRemoteIds the messages to tag
 * @param {Number} categoryId the category id
 * @param {String} folder the folder the ids are numbered in; INBOX when omitted -- a UID
 *   only numbers a message within its folder (EXO-90421)
 * @returns {Promise} resolves with the count of newly-tagged emails
 */
export function linkEmailsToCategory(mailRemoteIds, categoryId, folder) {
  const query = folder && folder !== 'INBOX' ? `?folder=${encodeURIComponent(folder)}` : '';
  return fetch(`/email-connector/rest/email-box/categories/${categoryId}${query}`, {
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(mailRemoteIds)
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when tagging emails');
    }
    return resp.json();
  });
}

/**
 * Remove a category from the given messages (by IMAP id).
 *
 * @param {Array<Number>} mailRemoteIds the messages to untag
 * @param {Number} categoryId the category id
 * @param {String} folder the folder the ids are numbered in; INBOX when omitted
 *   (EXO-90421, see linkEmailsToCategory)
 * @returns {Promise} resolves with the count of untagged emails
 */
export function unlinkEmailsFromCategory(mailRemoteIds, categoryId, folder) {
  const query = folder && folder !== 'INBOX' ? `?folder=${encodeURIComponent(folder)}` : '';
  return fetch(`/email-connector/rest/email-box/categories/${categoryId}${query}`, {
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    method: 'DELETE',
    body: JSON.stringify(mailRemoteIds)
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when removing category from emails');
    }
    return resp.json();
  });
}

/**
 * Reads one message in full.
 *
 * @param {Number} mailRemoteId the message's IMAP UID within its folder
 * @param {String} folder the folder that UID is numbered in; INBOX when omitted
 * @param {Object} options {broadcast}: false when the read must not count as the user
 *   opening the message -- a message the reader opened on its own, whose opening is
 *   signalled later by broadcastOpenEmail (EXO-90414). Counts when omitted.
 *   {remoteContent}: true when the user asked to load the images and other resources
 *   the message fetches from the internet (EXO-90841); held back when omitted.
 * @returns {Promise<Object>} the message
 */
export function getEmailByRemoteId(mailRemoteId, folder, options = {}) {
  const params = new URLSearchParams();
  if (folder && folder !== 'INBOX') {
    params.set('folder', folder);
  }
  if (options.broadcast === false) {
    params.set('broadcast', 'false');
  }
  if (options.remoteContent) {
    params.set('remoteContent', 'true');
  }
  const query = params.toString() ? `?${params.toString()}` : '';
  return fetch(`/email-connector/rest/email-box/${mailRemoteId}${query}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      throw new Error('Error when getting email detail');
    }
  });
}

/**
 * Whether a message is only its folder-list row: the listing leaves out the body and
 * the recipients of every mail (a draft is always read whole), while every full read
 * carries its recipients as a list, empty or not. Judged on the recipients rather
 * than on the body because a full message may legitimately have an empty body.
 *
 * @param {object} email the message
 * @returns {boolean} true when only the list row of the message is known
 */
export function isListingRow(email) {
  return !!email && !email.draftLocalId && !Array.isArray(email.to);
}

/**
 * The list row of a message whose full copy could not be read, made final: the
 * reader then renders what it has (sender, date, excerpt) with a "could not be
 * loaded" line and a retry, instead of a skeleton waiting for a copy that is not
 * coming. Marked `unavailable`: its empty recipients and missing body are NOT the
 * message's, so nothing may reply to it, forward it or quote it.
 *
 * @param {object} row the list row
 * @returns {object} a copy of the row that no longer reads as a listing row
 */
export function settleListingRow(row) {
  return { ...row, to: row.to || [], cc: row.cc || [], bcc: row.bcc || [], unavailable: true };
}

/**
 * The query naming the folder a conversation is read from, when that matters: opened
 * from the Trash or the Junk folder, the reader must see the conversation's copies in
 * that folder (EXO-89942), which every other read hides; opened from a mailbox
 * somebody shared with the user, the server keeps the conversation inside that mailbox
 * (EXO-90557) -- neither the user's own drafts nor their own copies are shown in it.
 * Any other folder adds nothing, so the request stays what it always was.
 *
 * @param {String} folder the folder the reader was opened from
 * @returns {String} the query string, empty unless the folder is one of those
 */
function openedFromQuery(folder) {
  // Any CUSTOM key, not only one the switcher already knows: a shared folder opened
  // before the switcher's entries load would otherwise be read as the user's own, and
  // the server answers an own custom key exactly as it answers no folder at all.
  return folder && (isReadOnlyFolder(folder) || String(folder).startsWith('CUSTOM:')) ? `?folder=${encodeURIComponent(folder)}` : '';
}

/**
 * Reads a cached conversation, as seen from the folder it is opened from.
 *
 * @param {String} threadId the conversation id
 * @param {String} folder the folder the reader was opened from (see openedFromQuery)
 * @returns {Promise<Array>} the conversation's cached messages
 */
export function getThreadByThreadId(threadId, folder) {
  return fetch(`/email-connector/rest/email-box/thread/${encodeURIComponent(threadId)}${openedFromQuery(folder)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      throw new Error('Error when getting the conversation');
    }
  });
}

/**
 * Completes a conversation from the provider's archive (Gmail All Mail) and returns
 * the whole thread. Slower than getThreadByThreadId (it may hit IMAP), so the reader
 * calls it in the background after rendering the cached thread.
 *
 * @param {String} threadId the conversation id
 * @param {String} folder the folder the reader was opened from (see openedFromQuery)
 * @returns {Promise<Array>} the thread including any recovered archived messages
 */
export function completeThreadByThreadId(threadId, folder) {
  return fetch(`/email-connector/rest/email-box/thread/${encodeURIComponent(threadId)}/complete${openedFromQuery(folder)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      throw new Error('Error when completing the conversation');
    }
  });
}

/**
 * Searches the WHOLE mailbox on the server (IMAP SEARCH over the remote folder),
 * not just the locally-cached window. Matches subject or sender, like the local
 * instant filter, so the two result sets agree. Each hit carries a `cached` flag
 * telling whether the message can be opened straight from the local cache.
 *
 * @param {String} query free text matched against subject or sender
 * @param {String} folder the folder to search: INBOX, SENT or ARCHIVE, searched on the
 *          mail server, or CUSTOM:<id> for a folder of a mailbox shared with the user,
 *          searched in the copy of it kept in eXo (EXO-90590)
 * @param {Number} limit how many hits to return (newest first)
 * @param {Boolean} favorites when true, only messages carrying the server's \Flagged
 *          flag come back -- in a shared mailbox, the owner's star as the copy holds
 *          it -- so the mailbox's Favorites chip narrows the search too
 * @param {Boolean} unread when true, only unread messages come back, for the same
 *          reason: the chip is lit, so it must still be filtering
 * @param {Object} criteria the advanced search's criteria (EXO-90838), may be absent:
 *          {from, to, words, after, before, attachment, categoryIds, attachmentTypes,
 *          attachmentName} -- the days as yyyy-MM-dd, the first included and the last
 *          excluded; an empty one is not sent; the categories, and the kind and name of
 *          an attachment, are eXo's, so only mail eXo holds can match them
 * @returns {Promise} resolves with { results, totalMatches }
 */
export function searchEmails(query, folder, limit, favorites, unread, criteria) {
  const params = searchParams(query, folder, limit, favorites, unread, criteria);
  return fetch(`/email-connector/rest/email-box/search?${params}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      throw new Error('Error when searching the mailbox');
    }
  });
}

/**
 * Searches one folder of the copy of the mailbox kept in eXo, with the advanced search's
 * criteria (EXO-90838): what the advanced search reads first, without touching the mail
 * server. Same parameters as searchEmails.
 *
 * @param {String} query free text matched against subject or sender, may be empty
 * @param {String} folder INBOX, SENT or ARCHIVE, or CUSTOM:<id> for a folder of a mailbox
 *          shared with the user
 * @param {Number} limit how many hits to return (newest first)
 * @param {Boolean} favorites when true, only starred messages
 * @param {Boolean} unread when true, only unread messages
 * @param {Object} criteria {from, to, words, after, before, attachment, categoryIds,
 *          attachmentTypes, attachmentName}
 * @returns {Promise} resolves with { results, totalMatches }; rejects with
 *          the response status on the error
 */
export function searchCachedFolder(query, folder, limit, favorites, unread, criteria) {
  return fetch(`/email-connector/rest/email-box/search/local?${searchParams(query, folder, limit, favorites, unread, criteria)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    }
    const error = new Error('Error when searching the copy of the mailbox');
    error.status = resp?.status;
    throw error;
  });
}

/**
 * The query of a search, as /search and /search/local take it: only what is set is sent.
 *
 * @param {String} query free text matched against subject or sender
 * @param {String} folder the folder to search
 * @param {Number} limit how many hits to return
 * @param {Boolean} favorites when true, only starred messages
 * @param {Boolean} unread when true, only unread messages
 * @param {Object} criteria the advanced search's criteria, may be absent
 * @returns {URLSearchParams} the query
 */
function searchParams(query, folder, limit, favorites, unread, criteria) {
  const params = new URLSearchParams({ query: query || '', limit });
  if (folder && folder !== 'INBOX') {
    params.append('folder', folder);
  }
  // Sent only when on: the endpoint defaults both to false, and an explicit
  // favorites=false would say "the caller considered this" when it has not.
  if (favorites) {
    params.append('favorites', 'true');
  }
  if (unread) {
    params.append('unread', 'true');
  }
  ['from', 'to', 'words', 'after', 'before'].forEach(name => {
    const value = (criteria?.[name] || '').trim();
    if (value) {
      params.append(name, value);
    }
  });
  if (criteria?.attachment) {
    params.append('attachment', 'true');
    // What the attachment must be (EXO-90910): one parameter per kind, and its name.
    (criteria.attachmentTypes || []).forEach(type => params.append('attachmentTypes', type));
    const attachmentName = (criteria.attachmentName || '').trim();
    if (attachmentName) {
      params.append('attachmentName', attachmentName);
    }
  }
  // The categories eXo filed the mail under, one parameter each (EXO-90888).
  (criteria?.categoryIds || []).forEach(id => params.append('categoryIds', id));
  return params;
}

/**
 * Fetches a search hit that lives OUTSIDE the locally-cached window: pulls that
 * one message from the server into the cache so the regular reader can open it.
 * While a synchronization is running the server refuses with 409 on purpose (it
 * would race the sync into duplicate rows); the rejection then carries
 * `status = 409` so the caller can retry after a short delay instead of
 * reporting an error.
 *
 * @param {Number} mailRemoteId the message's IMAP UID in the folder
 * @param {String} folder the folder the search hit came from
 * @returns {Promise} resolves with the full cached email
 */
export function fetchSearchedEmail(mailRemoteId, folder) {
  const query = folder && folder !== 'INBOX' ? `?folder=${encodeURIComponent(folder)}` : '';
  return fetch(`/email-connector/rest/email-box/search/${mailRemoteId}${query}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    }
    const error = new Error('Error when fetching the searched email');
    error.status = resp?.status;
    throw error;
  });
}

/**
 * Suggests recipients for a compose field: one ranked, de-duplicated list
 * merging the user's own contact store with the platform's people directory.
 * A blank term answers their top contacts rather than nothing, so opening the
 * field already offers the people they usually write to.
 *
 * @param {String} query what the user typed, may be blank
 * @param {Number} limit how many suggestions to ask for; the server caps it
 * @returns {Promise} resolves with an array of
 *          {address, displayName, avatarUrl, platformUser, profileUrl}
 */
export function suggestRecipients(query, limit) {
  const params = new URLSearchParams();
  if (query) {
    params.append('q', query);
  }
  params.append('limit', limit || 0);
  return fetch(`/email-connector/rest/contacts/suggest?${params}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'GET'
  }).then((resp) => {
    if (resp?.ok) {
      return resp.json();
    } else {
      throw new Error('Error when suggesting recipients');
    }
  });
}

/**
 * The `?folder=` suffix these actions address a message by.
 *
 * An IMAP UID numbers a message inside ONE folder, so every write has to name the
 * folder its ids came from. The folder wanted is always the ROW's own — never the one
 * the list happens to be showing: a search result, a favorite and the opened message
 * each carry a folder of their own, and they differ from the listed one.
 *
 * INBOX is left off the query rather than spelled out, because it is what the endpoints
 * default to and what every id written before the mailbox held other folders meant.
 *
 * @param {String} folder the folder the ids are numbered in
 * @returns {String} the query string to append, empty for the inbox
 */
function folderQuery(folder) {
  return folder && folder !== 'INBOX' ? `?folder=${encodeURIComponent(folder)}` : '';
}

/**
 * The query of a delete or a "Mark as spam": the folder the ids are numbered in, and
 * whether they name whole conversations (EXO-89942: the server then takes the
 * conversation's other messages along, wherever they are cached — the user's own
 * replies in Sent above all — so the result is the one Gmail gives).
 *
 * @param {String} folder the folder the ids are numbered in; INBOX when omitted
 * @param {Boolean} conversation whether the ids name whole conversations
 * @returns {String} the query string, empty when nothing needs saying
 */
function actionQuery(folder, conversation) {
  const params = [];
  if (folder && folder !== 'INBOX') {
    params.push(`folder=${encodeURIComponent(folder)}`);
  }
  if (conversation) {
    params.push('conversation=true');
  }
  return params.length ? `?${params.join('&')}` : '';
}

/**
 * Moves messages to the Trash folder.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs, within `folder`
 * @param {String} folder the folder those ids are numbered in; INBOX when omitted
 * @param {Boolean} conversation whether the ids name whole conversations, whose other
 *   messages go to the Trash too, from every folder (see actionQuery)
 * @returns {Promise} resolves with { failedDeletions }
 */
export function deleteEmails(mailRemoteIds, folder, conversation = false) {
  return fetch(`/email-connector/rest/email-box${actionQuery(folder, conversation)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'DELETE',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when deleting emails');
    }
    return resp.json();
  });
}

/**
 * Moves messages to the Archive folder.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs, within `folder`
 * @param {String} folder the folder those ids are numbered in; INBOX when omitted
 * @returns {Promise} resolves with { failedArchives }
 */
export function archiveEmails(mailRemoteIds, folder) {
  return fetch(`/email-connector/rest/email-box/archive${folderQuery(folder)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'DELETE',
    body: JSON.stringify(mailRemoteIds)
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when archiving emails');
    }
    return resp.json();
  });
}

export function synchronize() {
  return fetch('/email-connector/rest/email-box/synchronization', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST'
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when synchronizing email box');
    }
  });
}

/**
 * Reads the JSON body of an answer the server accepted. An empty body, or one that is
 * not JSON, reads as {}: the answer was accepted all the same. The catch covers this
 * parse only -- a refused answer is rejected by refusal() before it gets here, and
 * stays rejected.
 *
 * @param {Response} resp the accepted response
 * @returns {Promise<Object>} the parsed body, or {} when there is none to read
 */
function jsonOrEmpty(resp) {
  return resp.json().catch(() => ({}));
}

/**
 * Sends (or replies/forwards) an email. The whole email object is serialized, so
 * it also carries email.attachments = [{ uploadId, name, mimeType, size }], the
 * commons upload ids the backend resolves to bytes and attaches to the message.
 * From a mailbox shared with the user when `delegationId` names it, in which case a
 * copy is also filed in its owner's Sent folder (EXO-90551).
 *
 * In the owner's name when `sendMode` asks for it (EXO-90583): ON_BEHALF or AS, as the
 * owner allowed; the server checks it against her consent.
 *
 * @param {Object} email the composed email, including its optional attachments
 * @param {Number} delegationId the share the mail is sent from, or nothing
 * @param {String} sendMode ON_BEHALF or AS to write in the owner's name, or nothing
 * @returns {Promise<Object>} resolves once the email has been sent, with { ownerCopy } --
 *          FILED, FAILED or SKIPPED -- when a share is named; rejects with a
 *          {@link refusal} error -- its code says a share is gone, or why the owner's
 *          name could not be used
 */
export function sendEmail(email, delegationId, sendMode) {
  return fetch(`/email-connector/rest/email-box/send${sendQuery(delegationId, sendMode)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(email)
  }).then((resp) => {
    if (!resp?.ok) {
      return refusal(resp, 'Error when sending email');
    }
    return jsonOrEmpty(resp);
  });
}

/**
 * The query of a send: the share the mail belongs to, and the owner's name it goes out
 * in (EXO-90583) -- neither when the mail is the user's own.
 *
 * @param {Number} delegationId the share, or nothing
 * @param {String} sendMode ON_BEHALF or AS, or nothing (NONE is the user's own name)
 * @returns {String} the query, with its '?', or ''
 */
function sendQuery(delegationId, sendMode) {
  const params = [];
  if (delegationId) {
    params.push(`delegationId=${encodeURIComponent(delegationId)}`);
  }
  if (sendMode && sendMode !== 'NONE') {
    params.push(`sendMode=${encodeURIComponent(sendMode)}`);
  }
  return params.length ? `?${params.join('&')}` : '';
}

/**
 * Saves a draft.
 *
 * The `push` flag is the whole rhythm of the feature in one boolean. Without it
 * the call only writes the row here, which is instant and free and is what the
 * composer asks for on every pause in typing — that is what protects the user's
 * words. With it, the draft also goes up to the mail server's Drafts folder, so
 * the user's other mail clients can see it; that costs a full re-upload of the
 * message (IMAP has no update), so the composer only asks for it on close, before
 * a send, and after a couple of minutes of real inactivity.
 *
 * @param {Object} draft the composed draft; a blank draftLocalId starts a new one
 * @param {boolean} push whether to also upload it to the mail server
 * @returns {Promise} resolves with the draft as stored, carrying its local id,
 *          revision and state
 */
export function saveDraft(draft, push) {
  return fetch(`/email-connector/rest/email-box/drafts?push=${!!push}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(draft)
  }).then((resp) => {
    // 404 is not an error here, it is an answer: the draft this save was meant for
    // has been sent or discarded since the request left. Resolving with null lets the
    // composer forget it instead of retrying against an id that names nothing.
    if (resp?.status === 404) {
      return null;
    }
    if (!resp?.ok) {
      // With the server's code when it sent one: a first save naming a mailbox that is
      // not the user's is refused with its own (EXO-90595).
      return refusal(resp, 'Error when saving draft');
    }
    return resp.json();
  });
}

/**
 * Keeps a text as a new draft with its files, in one step (EXO-98726): the draft exists
 * with its text and every file that could be carried, or not at all. Asked again under the
 * same local id, the draft already kept is answered.
 *
 * @param {Object} draft the draft to create, its draftLocalId a UUID chosen here
 * @param {string} sourceDraftLocalId the draft the text was written in, may be null
 * @param {Array} files the files it showed: {id, name} of that draft, or {uploadId, name,
 *          mimeType} just added
 * @param {boolean} push whether to also upload it to the mail server
 * @returns {Promise<Object>} {draft, notKept, copies}: the draft as stored, the names of the
 *          files it does not have, and the id of each copy by the id of the file it is made
 *          from or by its upload id
 */
export function keepAsNewDraft(draft, sourceDraftLocalId, files, push) {
  return fetch(`/email-connector/rest/email-box/drafts/keep?push=${!!push}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify({
      draft,
      sourceDraftLocalId,
      files: files.map(({id, uploadId, name, mimeType}) => ({id, uploadId, name, mimeType})),
    })
  }).then(resp => (resp?.ok ? resp.json() : refusal(resp, 'Error when keeping a text as a new draft')));
}

/**
 * The mailbox shared with the user that one of their drafts belongs to (EXO-90595), as
 * the server knows it: {delegationId, ownerFullName, ownerMailbox, shared}, or null for a
 * draft of the user's own mailbox.
 *
 * @param {string} draftLocalId the draft's local id
 * @returns {Promise<Object>} the mailbox, or null
 */
export function getDraftMailbox(draftLocalId) {
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/mailbox`, {
    credentials: 'include',
    method: 'GET',
  }).then(resp => {
    if (resp?.status === 204) {
      return null;
    }
    if (!resp?.ok) {
      return refusal(resp, 'Error when reading the mailbox of a draft');
    }
    return resp.json();
  });
}

/**
 * Sends a draft.
 *
 * Not the ordinary send followed by a tidy-up from here: the save, the send and the
 * removal of both copies happen on the server, in one order, because what has to be
 * true if a step fails halfway is not something a browser can hold together. The
 * body is what the composer is showing — that text is written to the draft before
 * anything is transmitted.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {Object} draft the composed draft as the composer is showing it
 * @param {Number} delegationId the share the draft is sent from, or nothing -- a copy
 *        is then also filed in the owner's Sent (EXO-90551)
 * @param {String} sendMode deprecated (EXO-90584): the draft's own sendMode, carried in
 *        its body or stored, is the name it goes out in; this is read only for a draft
 *        that records none, and refused (emailConnector.sendMode.mismatch) when it is not
 *        the draft's. The composer passes nothing
 * @returns {Promise<Object>} resolves once the mail is out and the draft is gone, with
 *          { ownerCopy } when a share is named; rejects with a {@link refusal} error -- its
 *          code says a share is gone, or why the owner's name could not be used
 */
export function sendDraft(draftLocalId, draft, delegationId, sendMode) {
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/send${sendQuery(delegationId, sendMode)}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(draft)
  }).then((resp) => {
    if (!resp?.ok) {
      return refusal(resp, 'Error when sending draft');
    }
    return jsonOrEmpty(resp);
  });
}

/**
 * Attaches an uploaded file to a draft.
 *
 * The upload is copied server-side into the platform's file store, so the file stops
 * depending on the browser session that produced it: a commons upload is a temporary
 * file, and a draft's whole purpose is to be there tomorrow. Until this call returns,
 * the file exists only as an upload id and a draft resumed later would show a chip
 * that resolves to nothing.
 *
 * Answers the draft as it now stands, with its attachments and its stepped revision —
 * attaching is an edit, and the caller has to take the new revision on board or its
 * next autosave will be dropped as stale.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {Object} attachment { uploadId, name, mimeType, size }
 * @returns {Promise} resolves with the draft, attachments included
 */
export function addDraftAttachment(draftLocalId, attachment) {
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/attachments`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST',
    body: JSON.stringify(attachment)
  }).then(resp => {
    if (!resp?.ok) {
      return resp.text().then(code => {
        const error = new Error(code || 'Error when attaching the file to the draft');
        error.status = resp?.status;
        throw error;
      });
    }
    return resp.json();
  });
}

/**
 * Carries the files of a message being forwarded onto the draft that forwards it.
 *
 * The caller names the MESSAGE and never its parts: which files are taken is decided
 * server-side from the cached rows of a message that is the caller's own. There is no
 * upload and no client-side size arithmetic either — a received attachment's size is
 * not cached anywhere, so only the server can weigh a forward against the cap.
 *
 * Answers { draft, notAttached }: the draft as it now stands, attachments included and
 * revision stepped, and the names of the files that were NOT attached — too large to
 * send, or unreadable. Nothing fails for one file; what came across is on the draft and
 * what did not is named, so the caller can show both.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {Number} mailRemoteId the IMAP UID of the message being forwarded
 * @param {string} folder the folder that message is listed in; blank means INBOX
 * @returns {Promise} resolves with { draft, notAttached }
 */
export function addForwardedAttachments(draftLocalId, mailRemoteId, folder) {
  const params = new URLSearchParams({mailRemoteId});
  if (folder) {
    params.append('folder', folder);
  }
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/attachments/forwarded?${params}`, {
    credentials: 'include',
    method: 'POST'
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when carrying the forwarded files onto the draft');
    }
    return resp.json();
  });
}

/**
 * Removes a file from a draft.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {Number} attachmentId the attachment's own id
 * @returns {Promise} resolves with the draft as it now stands
 */
export function removeDraftAttachment(draftLocalId, attachmentId) {
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/attachments/${attachmentId}`, {
    credentials: 'include',
    method: 'DELETE'
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when removing the file from the draft');
    }
    return resp.json();
  });
}

/**
 * The address a draft's own attachment is read from.
 *
 * Not the received-attachment URL, and it cannot be: that one addresses a message by
 * its IMAP UID, and a draft that has not been uploaded has none at all.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {Number} attachmentId the attachment's own id
 * @returns {String} the URL its content can be read from
 */
export function getDraftAttachmentUrl(draftLocalId, attachmentId) {
  return `/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}/attachments/${attachmentId}`;
}

/**
 * Discards a draft.
 *
 * The refusal carries the HTTP status on the Error, because not every refusal means
 * the same thing to the user: a 409 says the mail is on its way out (a scheduled send
 * has already claimed the draft) and nothing the user does here will change that,
 * while anything else is an ordinary failure they can retry. The callers that only
 * ever discard one draft ignore the field and keep showing their one message.
 *
 * @param {string} draftLocalId the draft's local id
 * @param {number} readRevision the revision of the text the user had on screen: a draft
 *          written since is not deleted, and refused with
 *          emailConnector.drafts.changedElsewhere (EXO-98514). Absent, the draft is
 *          deleted whatever it says
 * @returns {Promise} resolves once the draft is gone; rejects with an Error carrying
 *          `status`, the HTTP status the server answered
 */
export function deleteDraft(draftLocalId, readRevision) {
  const read = readRevision ? `?readRevision=${readRevision}` : '';
  return fetch(`/email-connector/rest/email-box/drafts/${encodeURIComponent(draftLocalId)}${read}`, {
    credentials: 'include',
    method: 'DELETE'
  }).then((resp) => {
    if (!resp?.ok) {
      // With the server's code: a scheduled draft being sent is refused with one
      // (emailConnector.scheduled.sending, EXO-90434).
      return refusal(resp, 'Error when deleting draft');
    }
  });
}

/**
 * Counts one opening of a message by the user -- for a message the reader opened on
 * its own, read with {broadcast: false}, once the user has stayed on it (EXO-90414).
 *
 * @returns {Promise<void>} resolved once the server took it
 */
export function broadcastOpenEmail() {
  return fetch('/email-connector/rest/email-box/open/broadcast', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST'
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when broadcasting an email opening');
    }
  });
}

// How many discards travel at once.
//
// A discard opens its own IMAP session server-side: removeServerDraftCopy connects,
// removes the copy in the Drafts folder and closes, once per draft. This bound caps how
// many of those exist AT ONE MOMENT; it does not reduce how many there are, which is
// one per draft as long as the endpoint is per-draft. A server-side bulk discard
// sharing one store is the only thing that would, and that is a decision for the
// add-on's owner, not for this loop.
//
// Four is a judgement, not a measurement: comfortably under the concurrent-connection
// limit of the providers this add-on connects to, on top of whatever the user's sync
// job holds, and enough that a mailbox clean-up does not feel serialised. A provider
// that throttles will surface as the ratio the alert shows ("4 of 6 discarded").
const DISCARD_CONCURRENCY = 4;

/**
 * Discards several drafts — the bulk Discard of the selection toolbar.
 *
 * There is no bulk endpoint on purpose: discarding a draft is not a folder move but a
 * per-draft operation, taken under that draft's own lock, that removes the copy in the
 * mail server's Drafts folder before the local row (EmailBoxService#deleteDraft). The
 * loop here is the honest shape of that, bounded so a large selection does not open one
 * IMAP session per draft at once.
 *
 * Nothing is aborted when one draft fails: the remaining ones are still the user's to
 * throw away, and the outcome says how many of each kind there were so the caller can
 * report "4 of 6" rather than "it failed".
 *
 * @param {Array<String>} draftLocalIds the drafts' local ids; blanks are ignored
 * @param {Number} concurrency how many requests travel at once
 * @returns {Promise<Object>} resolves with { discarded, failed, conflicted } — the last
 *          being the drafts the server refused with a 409 because their scheduled send
 *          is already under way
 */
export function discardDrafts(draftLocalIds, concurrency = DISCARD_CONCURRENCY) {
  const queue = (draftLocalIds || []).filter(draftLocalId => !!draftLocalId);
  const outcome = { discarded: 0, failed: 0, conflicted: 0 };
  if (!queue.length) {
    return Promise.resolve(outcome);
  }
  let next = 0;
  // A worker pulls the next id off the queue until there is none left, rather than a
  // loop awaiting each request: the same bound, without serialising the batch and
  // without holding a whole selection's promises open at once.
  const runNext = () => {
    if (next >= queue.length) {
      return Promise.resolve();
    }
    const draftLocalId = queue[next++];
    return deleteDraft(draftLocalId)
      .then(() => {
        outcome.discarded++;
      }, error => {
        if (error?.status === 409) {
          outcome.conflicted++;
        } else {
          outcome.failed++;
        }
      })
      .then(runNext);
  };
  const workers = [];
  for (let worker = 0; worker < Math.min(concurrency, queue.length); worker++) {
    workers.push(runNext());
  }
  return Promise.all(workers).then(() => outcome);
}

export function broadcastAccessWebmail() {
  return fetch('/email-connector/rest/email-box/webmail/broadcast', {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'POST'
  }).then((resp) => {
    if (!resp?.ok) {
      throw new Error('Error when broadcasting access to webmail');
    }
  });
}

export function formatDateString(dateToFormat, yesterdayLabel, atLabel, fullDate) {
  const today = new Date();
  today.setHours(0,0,0,0);
  const resetDateToFormat = new Date(dateToFormat);
  resetDateToFormat.setHours(0,0,0,0);
  let options = {};
  const localeOfUser = eXo.env.portal.language.replace('_', '-');
  const differenceInDays = Math.abs(today.getTime() - resetDateToFormat.getTime()) / (24*60*60*1000);

  if (fullDate) {
    const dateOptions = {
      weekday: 'short',
      day: 'numeric',
      month: 'short',
      year: 'numeric'
    };
    const timeOptions = {
      hour: '2-digit',
      minute: '2-digit'
    };
    const datePart = new Intl.DateTimeFormat(localeOfUser, dateOptions).format(new Date(dateToFormat));
    const timePart = new Intl.DateTimeFormat(localeOfUser, timeOptions).format(new Date(dateToFormat));
    return atLabel ? `${datePart} ${atLabel} ${timePart}` : `${datePart} ${timePart}`;
  }

  if (differenceInDays === 0) { // In today
    options = {
      hour: '2-digit', 
      minute: '2-digit'
    };
    return new Date(dateToFormat).toLocaleTimeString(localeOfUser, options);
  }
  else if (differenceInDays === 1) { // In yesterday
    return yesterdayLabel;
  }
  else if (differenceInDays < 7) { // In the same week
    options = {
      weekday: 'long'
    };
    return new Date(resetDateToFormat).toLocaleDateString(localeOfUser, options).replace(/^\p{L}/u, c => c.toUpperCase());
  } else if (differenceInDays < 31) {// In the last 31 days
    options = {
      weekday: 'short',
      style: 'short',
      month: 'short',
      day: 'numeric',
    };
    return new Date(resetDateToFormat.getTime()).toLocaleDateString(localeOfUser, options);
  } else {
    options = {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric'
    };
    return new Date(resetDateToFormat.getTime()).toLocaleDateString(localeOfUser, options);
  }
}

/**
 * Marks messages read or unread, locally and on the mail server.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs, within `folder`
 * @param {Boolean} readStatus true to mark read, false to mark unread
 * @param {String} folder the folder those ids are numbered in; INBOX when omitted
 * @returns {Promise} resolves with { failedUpdates } — the pushes the mail server did
 *          not take, whose local change the backend has already reverted
 */
export function updateEmailsReadStatus(mailRemoteIds, readStatus, folder) {
  const folderParam = folder && folder !== 'INBOX' ? `&folder=${encodeURIComponent(folder)}` : '';
  return fetch(`/email-connector/rest/email-box?readStatus=${readStatus}${folderParam}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'PATCH',
    body: JSON.stringify(mailRemoteIds)
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when updating emails read status');
    }
    return resp.json();
  });
}

/**
 * Favorites or unfavorites messages (by IMAP id): sets or clears the mail server's own
 * \Flagged flag, so the change shows in every client reading this mailbox. The
 * server updates its local mirror first, then pushes each flag to IMAP, and
 * REVERTS the local change of every message the server refused — the answer's
 * failedUpdates says how many. The caller must reflect that outcome instead of
 * assuming the push succeeded: a favorite left lit that the server rejected would
 * silently vanish at the next synchronization.
 *
 * @param {Array<Number>} mailRemoteIds the IMAP UIDs of the messages, within `folder`
 * @param {Boolean} favorite true to favorite, false to unfavorite
 * @param {String} folder the folder the messages are listed in (INBOX when omitted): a
 *          UID numbers a message within one folder, so it is part of the address
 * @returns {Promise} resolves with { failedUpdates }
 */
export function updateEmailsFavoriteStatus(mailRemoteIds, favorite, folder) {
  // The endpoint keeps the server's own vocabulary: it pushes the IMAP \Flagged
  // flag, so its path and parameter are named after it. Only what the user reads
  // says "favorite".
  const folderParam = folder && folder !== 'INBOX' ? `&folder=${encodeURIComponent(folder)}` : '';
  return fetch(`/email-connector/rest/email-box/starred?starred=${favorite}${folderParam}`, {
    headers: {
      'Content-Type': 'application/json'
    },
    credentials: 'include',
    method: 'PATCH',
    body: JSON.stringify(mailRemoteIds)
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('Error when updating emails favorite status');
    }
    return resp.json();
  });
}

export function getAttachmentIcon(mimeType) {
  return attachmentMapIconsExtensions.get(mimeType.toLowerCase()) || file;
}

export async function downloadAttachment(attachment, signal) {
  const url = getAttachmentUrl(attachment);
  try {
    const response = await fetch(url, { signal });
    if (!response.ok) {
      throw new Error('Error when downloading attachment');
    }
    const contentDisp = response.headers.get('Content-Disposition');
    let filename = attachment.name;
    if (contentDisp) {
      const match = contentDisp.match(/filename\*?=UTF-8''([^;]+)/);
      if (match) {
        filename = decodeURIComponent(match[1]);
      }
    }
    const blob = await response.blob();
    const blobUrl = URL.createObjectURL(blob);
    triggerDownload(blobUrl, filename);
    setTimeout(() => {
      URL.revokeObjectURL(blobUrl);
    }, 60000);
  } catch (e) {
    if (e.name !== 'AbortError') {
      console.error('Error when downloading attachment:', e);
    }
  }
}

export function triggerDownload(fileUrl, filename) {
  const link = document.createElement('a');
  link.href = fileUrl;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
}

export async function getSubcategoryIds(categoryId) {
  if (!categoryId) {
    return [];
  }
  const subcategoyIds = await Vue.prototype.$categoryService.getSubcategoryIds(categoryId, {
    offset: 0,
    limit: -1,
    depth: -1
  });
  return [...new Set([categoryId, ...subcategoyIds])];
}
// Attachment types the platform can show without any copy in the Drive: the
// preview dialog shipped by social listens globally for open-attachments-preview
// and renders straight from a URL.
const URL_PREVIEWABLE_TYPES = ['image/', 'audio/', 'video/'];

/**
 * The types OnlyOffice declares it can open. Registered by the OnlyOffice add-on
 * into the shared 'documents' extension point, so this works without any build
 * dependency on documents; when that add-on isn't installed the list is empty and
 * every attachment simply keeps downloading, which is the right degradation.
 *
 * @returns {Array} the supported document type descriptors, empty when none
 */
function supportedDocumentTypes() {
  // extensionRegistry is injected into the bundle as a shared module, it is not a
  // window global: reading it from window silently yields nothing at all.
  return extensionRegistry?.loadExtensions('documents', 'supported-document-types') || [];
}

/**
 * Whether the Documents add-on is deployed, hence whether its attachments drawer
 * can be opened at all. Same probe the composer uses: the picker is contributed by
 * Documents at runtime, so its absence is detected rather than declared.
 *
 * @returns {Boolean} true when the Documents add-on is on the page
 */
export function isDocumentsDeployed() {
  return extensionRegistry?.loadExtensions('RichEditor', 'ckeditor-extensions').some(extension => extension.id === 'attachFile')
    || !!Vue.prototype.$attachmentService;
}

/**
 * The address the attachment bytes are served from. No portal context prefix: the
 * add-on mounts its own REST context, and prefixing it lands on the portal itself,
 * which answers a page with 200 instead of the file.
 *
 * The folder is part of the address rather than a detail: IMAP numbers messages per
 * folder, so the same mailRemoteId names a different message in the inbox and in
 * Sent. Without it, an attachment on a message the user sent or archived could not
 * be downloaded at all. It rides on the attachment itself (the server stamps it on
 * every attachment it maps) so that every caller here — the download, the preview,
 * the OnlyOffice hand-off — is addressed correctly without each one having to hold
 * the message its file came from.
 *
 * Omitted rather than defaulted to INBOX when the attachment does not carry one, so
 * an older cached payload keeps meaning what it always meant: the server's own
 * default is the inbox.
 *
 * @param {Object} attachment the received attachment
 * @returns {String} the URL its content can be read from
 */
export function getAttachmentUrl(attachment) {
  if (isDraftOwnFile(attachment)) {
    return getDraftAttachmentUrl(attachment.draftLocalId, attachment.id);
  }
  const base = `/email-connector/rest/email-box/attachments/${attachment.mailRemoteId}/${attachment.attachmentRemoteId}`;
  return attachment.folder ? `${base}?folder=${encodeURIComponent(attachment.folder)}` : base;
}

/**
 * Whether the bytes of this attachment are the draft's own, held by the platform,
 * rather than a part of a message sitting on the mail server.
 *
 * The absence of a part path is what says so, not the folder: a draft imported from
 * another client still HAS one until the file is copied over here, and until then it
 * really is read from the server's copy. Asking 'is this in DRAFTS' would send those
 * to the draft address, which serves the file store only, and 404 on every one.
 *
 * @param {Object} attachment the attachment being addressed
 * @returns {Boolean} true when it must be addressed by its draft
 */
function isDraftOwnFile(attachment) {
  return !attachment?.attachmentRemoteId && !!attachment?.draftLocalId && !!attachment?.id;
}

/**
 * What tells one attachment from another when a copy of it is remembered: a message
 * part is named by its folder, its mail and its part path, since IMAP numbers the
 * messages of each folder on their own (see getAttachmentUrl); a draft's own file by
 * its draft and its id, since it has no part path and every file of a draft would
 * otherwise share one name.
 *
 * @param {Object} attachment the attachment being addressed
 * @returns {String} a name no other attachment answers to
 */
function attachmentKey(attachment) {
  return isDraftOwnFile(attachment)
    ? `draft:${attachment.draftLocalId}/${attachment.id}`
    : `${attachment.folder || ''}/${attachment.mailRemoteId}/${attachment.attachmentRemoteId}`;
}

/**
 * The content type of an attachment, in the shape the rest of the platform uses.
 * A mail header is not normalised: the server hands back things like 'IMAGE/PNG'
 * and may append parameters, as in 'text/plain; charset=UTF-8'. Comparing that
 * raw is why nothing ever matched, so keep every comparison going through here.
 *
 * @param {Object} attachment the received attachment
 * @returns {String} the bare content type, lower case, without its parameters
 */
function normaliseMimeType(attachment) {
  return (attachment?.mimeType || '').split(';')[0].trim().toLowerCase();
}

/**
 * Whether the platform preview dialog can render the attachment from its URL alone.
 *
 * @param {Object} attachment the received attachment
 * @returns {Boolean} true for an image, a sound or a video
 */
export function isUrlPreviewable(attachment) {
  const mimeType = normaliseMimeType(attachment);
  return URL_PREVIEWABLE_TYPES.some(type => mimeType.startsWith(type));
}

/**
 * Whether OnlyOffice declares it can open the attachment, which also means the
 * add-on is installed at all.
 *
 * @param {Object} attachment the received attachment
 * @returns {Boolean} true when a registered document type matches
 */
export function isEditorPreviewable(attachment) {
  const mimeType = normaliseMimeType(attachment);
  return supportedDocumentTypes().some(type => (type.mimeType || '').toLowerCase() === mimeType);
}

/**
 * Opens an image, audio or video attachment in the platform preview dialog,
 * straight from its URL. Nothing is written to the Drive.
 *
 * @param {Object} attachment the received attachment to preview
 * @returns {void}
 */
export function previewAttachmentFromUrl(attachment) {
  // The dialog only needs this to tell one attachment from another, but a draft's
  // own file has no part path, so every one of them would answer to the same "null"
  // and the dialog would treat two different files as the same one.
  const id = String(attachment.attachmentRemoteId || attachment.id);
  document.dispatchEvent(new CustomEvent('open-attachments-preview', {
    detail: {
      id,
      attachments: [{
        id,
        filename: attachment.name,
        downloadUrl: getAttachmentUrl(attachment),
        // the preview dialog reads 'mimetype', not 'mimeType', and picks its
        // renderer by matching the type as-is, so hand it the normalised one
        mimetype: normaliseMimeType(attachment),
      }],
    },
  }));
}

// Where a received attachment is stored when it has to become a real document.
// Two spellings on purpose: the platform keeps the capitalised title for display
// but stores the node under a lower-cased name, and the attachments service
// resolves the destination it is given as a JCR path verbatim.
const RECEIVED_FOLDER_TITLE = 'Received';

export const ATTACHMENTS_FOLDER_TITLE = 'Mail Attachments';

const RECEIVED_FOLDER_TITLES = [ATTACHMENTS_FOLDER_TITLE, RECEIVED_FOLDER_TITLE];

// The node path 'Mail Attachments' resolves to. The platform keeps the capitalised
// title for display but stores the node under a lower-cased name, and both the ECMS
// upload endpoint and the folder picker match path segments verbatim — so a display
// title handed to either would create a second, differently-cased duplicate folder.
export const ATTACHMENTS_FOLDER_PATH = ATTACHMENTS_FOLDER_TITLE.toLowerCase();

// The user's own Drive, where received attachments land by default.
const PERSONAL_DRIVE_NAME = 'Personal Documents';

const DEFAULT_WORKSPACE = 'collaboration';

// Documents already materialised in this page, keyed by mail id + part id AND by
// destination, so opening the same attachment twice reuses its document instead of
// copying it again — while storing it somewhere else really does store it there
// rather than hand back the copy made for another folder.
const materialisedDocuments = {};

/**
 * Creates a folder in the user's Drive, ignoring the answer: it is called to make
 * sure the folder is there, and it already existing is the expected outcome.
 *
 * @param {String} ownerId the identity the Drive belongs to
 * @param {String} name the folder title
 * @param {String} parentId the id of the folder it goes in, root when absent
 * @returns {Promise} resolved once the server has answered, never rejected
 */
function createFolder(ownerId, name, parentId) {
  const params = new URLSearchParams({ ownerId, name });
  if (parentId) {
    params.append('parentid', parentId);
  } else {
    params.append('folderPath', '');
  }
  return fetch(`${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents/folder?${params}`, {
    credentials: 'include',
    method: 'POST',
  }).catch(() => null);
}

/**
 * Looks a folder up by title among the folders of a parent.
 *
 * @param {String} ownerId the identity the Drive belongs to
 * @param {String} name the folder title to look for
 * @param {String} parentFolderId the folder to look into, root when absent
 * @returns {Promise} resolved with the folder, or null when it isn't there
 */
function findFolder(ownerId, name, parentFolderId) {
  const params = new URLSearchParams({ ownerId, listingType: 'FOLDER', limit: '200' });
  if (parentFolderId) {
    params.append('parentFolderId', parentFolderId);
  }
  return fetch(`${eXo.env.portal.context}/${eXo.env.portal.rest}/v1/documents?${params}`, {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  }).then(response => response.json())
    .then(body => {
      const items = Array.isArray(body) && body || body.documents || body.items || [];
      return items.find(item => (item.name || item.title) === name);
    })
    .catch(() => null);
}

/**
 * The JCR path a chain of folder titles resolves to. The platform keeps the
 * capitalised title for display but stores the node under a lower-cased name, and
 * the attachments service resolves the destination it is given verbatim.
 *
 * @param {Array} folderTitles the folder titles, outermost first
 * @returns {String} the path to hand to the upload service
 */
function toFolderPath(folderTitles) {
  return folderTitles.map(title => title.toLowerCase()).join('/');
}

/**
 * Makes sure a whole chain of folders exists in the user's Drive, creating each
 * level under the previous one. The folders are addressed by path afterwards, so
 * this only guarantees they are there.
 *
 * @param {Array} folderTitles the folder titles, outermost first
 * @returns {Promise} resolved once every level is known to exist
 */
function ensureFolderPath(folderTitles) {
  const ownerId = eXo.env.portal.userIdentityId;
  if (!ownerId) {
    return Promise.resolve();
  }
  return ensureFolder(ownerId, folderTitles, 0, null);
}

/**
 * Creates one level of a folder chain, then goes on with the next one under it.
 * Recursive rather than a loop because a level can only be created once the id of
 * its parent is known, hence one round trip after the other.
 *
 * @param {String} ownerId the identity the Drive belongs to
 * @param {Array} folderTitles the folder titles, outermost first
 * @param {Number} index the level being created
 * @param {String} parentId the id of the level above, null at the root
 * @returns {Promise} resolved once this level and the ones below it exist
 */
function ensureFolder(ownerId, folderTitles, index, parentId) {
  const title = folderTitles[index];
  // Look the level up first and only create it when it is missing. Creating it blindly
  // works — the server answers 409 for an existing folder and fetch does not reject on
  // it — but the browser still logs that 409 to the console on every save, which reads
  // as an error to anyone watching. A lookup first keeps the console clean.
  return findFolder(ownerId, title, parentId)
    .then(existing => existing || createFolder(ownerId, title, parentId)
      .then(() => findFolder(ownerId, title, parentId)))
    .then(folder => {
      if (!folder || index === folderTitles.length - 1) {
        return null;
      }
      return ensureFolder(ownerId, folderTitles, index + 1, folder.id);
    });
}

/**
 * Reads a received attachment back as a File, the shape every upload path of the
 * platform takes, whether it is the commons upload service or the Documents drawer.
 *
 * @param {Object} attachment the received attachment
 * @returns {Promise} resolved with the attachment content as a File
 */
export async function fetchAttachmentFile(attachment) {
  const response = await fetch(getAttachmentUrl(attachment), { credentials: 'include' });
  if (!response.ok) {
    throw new Error(`Could not read the attachment (${response.status})`);
  }
  const blob = await response.blob();
  return new File([blob], attachment.name, { type: attachment.mimeType || blob.type });
}

/**
 * Copies a received attachment into the Drive and returns its document id, going
 * through the very same upload the Documents picker uses so the file is ingested
 * exactly like any other upload rather than through a side door.
 *
 * The result is memoised on the attachment AND on its destination: the same
 * attachment asked for twice is copied once, but asking for it in another folder
 * really stores it there instead of handing back the copy made for the first one.
 *
 * @param {Object} attachment the received attachment to materialise
 * @param {Array} folderTitles the destination folder titles, outermost first
 * @param {String} driveName the Drive to store into, the user's own by default
 * @param {String} workspace the JCR workspace of that Drive
 * @returns {Promise} resolved with the id of the created document
 */
export function materialiseAttachment(attachment, folderTitles = RECEIVED_FOLDER_TITLES, driveName = PERSONAL_DRIVE_NAME, workspace = DEFAULT_WORKSPACE) {
  // Only the user's own Drive is addressed by identity and can be created through
  // the documents folder REST; anywhere else the folder is one the picker returned,
  // so it already exists and there is nothing to create.
  const titlesToEnsure = driveName === PERSONAL_DRIVE_NAME && folderTitles.length ? folderTitles : null;
  return materialiseAttachmentAt(attachment, toFolderPath(folderTitles), driveName, workspace, titlesToEnsure);
}

/**
 * Copies a received attachment into an already-known Drive folder and returns its
 * document id. This is the picker-facing variant of materialiseAttachment: the
 * destination is a drive-root-relative node path used VERBATIM — exactly what the
 * revamped Documents folder picker returns — so no title lower-casing is applied
 * and, unless a folder chain is explicitly given, nothing is created: the picker
 * only ever returns folders that exist.
 *
 * @param {Object} attachment the received attachment to materialise
 * @param {String} destination the drive-root-relative node path ('' for the root)
 * @param {String} driveName the legacy ECMS Drive name to store into
 * @param {String} workspace the JCR workspace of that Drive
 * @param {Array} folderTitlesToEnsure folder titles to create first, or null
 * @returns {Promise} resolved with the id of the created document
 */
export function materialiseAttachmentAt(attachment, destination, driveName = PERSONAL_DRIVE_NAME, workspace = DEFAULT_WORKSPACE, folderTitlesToEnsure = null) {
  const key = `${attachmentKey(attachment)}@${driveName}:${workspace}:${destination}`;
  if (materialisedDocuments[key]) {
    return materialisedDocuments[key];
  }
  const promise = (async () => {
    if (folderTitlesToEnsure && folderTitlesToEnsure.length) {
      await ensureFolderPath(folderTitlesToEnsure);
    }
    const file = await fetchAttachmentFile(attachment);
    const uploadId = Vue.prototype.$uploadService.generateRandomId();
    await Vue.prototype.$uploadService.upload(file, uploadId);

    const params = new URLSearchParams({
      workspaceName: workspace,
      driveName: driveName,
      currentFolder: destination,
      currentPortal: eXo.env.portal.portalName,
      uploadId,
      fileName: attachment.name,
      language: eXo.env.portal.language,
      // keep both copies rather than overwrite a same-named file from another mail
      existenceAction: 'keep',
      action: 'save',
    });
    const saved = await fetch(`${eXo.env.portal.context}/${eXo.env.portal.rest}/managedocument/uploadFile/control?${params}`, {
      credentials: 'include',
    });
    if (!saved.ok) {
      throw new Error(`Could not store the attachment (${saved.status})`);
    }
    // the upload service answers in XML, the document id is its UUID
    const document = new DOMParser().parseFromString(await saved.text(), 'text/xml');
    const documentId = document.querySelector('UUID')?.textContent
      || document.documentElement?.getAttribute('UUID');
    if (!documentId) {
      throw new Error('The stored attachment has no document id');
    }
    return documentId;
  })();
  materialisedDocuments[key] = promise;
  promise.catch(() => delete materialisedDocuments[key]);
  return promise;
}

/**
 * The address of the OnlyOffice editor for a stored document. Built the way the
 * Documents add-on builds it: on the meta portal, since the mail box is opened
 * from any page and the current portal can be a space, which has no editor.
 *
 * @param {String} documentId the id of the stored document
 * @param {String} mode 'view' to open read only, editable when absent
 * @returns {String} the editor URL, coming back to the current page when closed
 */
export function getEditorUrl(documentId, mode) {
  const portal = eXo.env.portal.metaPortalName || eXo.env.portal.portalName;
  const modeParam = mode && `&mode=${mode}` || '';
  return `${eXo.env.portal.context}/${portal}/oeditor?docId=${documentId}${modeParam}&backTo=${window.location.pathname}`;
}

/**
 * Shows a toast through the platform's global alert bus. Used from here rather than a
 * component's $root because the save completes asynchronously, after the user has
 * picked a folder, when the click that started it is long gone.
 *
 * When a link is given the toast carries a link button (the platform alert's
 * alertLink / alertLinkText pair, opened in a new tab) so the user can jump
 * straight to what the toast talks about, e.g. the freshly stored document.
 *
 * @param {String} alertMessage the already-translated message to show
 * @param {String} alertType 'success' or 'error'
 * @param {String} alertLink the address the toast's link button opens, or null
 * @param {String} alertLinkText the already-translated link button text
 * @returns {void}
 */
function notify(alertMessage, alertType, alertLink = null, alertLinkText = null) {
  document.dispatchEvent(new CustomEvent('alert-message', {
    detail: {
      alertType,
      alertMessage,
      alertLink: alertLink || null,
      alertLinkText: alertLink && alertLinkText || null,
      alertLinkTarget: alertLink && '_blank' || null,
    },
  }));
}

/**
 * The address of the Documents application showing the given folder. A folder in a
 * space drive opens the Documents app of that space (its own context); a folder in
 * the personal drive opens it on the meta portal. Which drive is shown is decided by
 * folderId, not by the site: the documents node is declared on the global site and is
 * reachable under any of them. Both read folderId from the URL.
 *
 * eXo.env.portal.defaultPath is NOT the site root — the portal fills it with the
 * user's chosen home page — so appending a page to it lands nowhere as soon as that
 * home page is set to anything but the site root.
 *
 * @param {Object} pickerDetail the folder picker's selection event detail
 * @returns {String} the documents page URL for the picked folder
 */
function getDocumentsFolderUrl(pickerDetail) {
  const params = new URLSearchParams({ folderId: pickerDetail.folderId });
  if (pickerDetail.spaceId) {
    // the space's own Documents app
    return `${eXo.env.portal.context}/s/${pickerDetail.spaceId}/documents?${params}`;
  }
  // the user's personal Documents, as the Documents app addresses them itself
  return `${eXo.env.portal.context}/${eXo.env.portal.defaultPortal}/documents?${params}`;
}

/**
 * Where a completed save can be seen: the destination folder opened in Documents,
 * whether one attachment or several were saved. It opens the folder listing rather
 * than a document preview on purpose — the user asked to land in the folder, not in
 * the editor. Null — meaning a plain toast — when the picker did not hand back the
 * folder id.
 *
 * @param {Array} documentIds the ids of the stored documents
 * @param {Object} pickerDetail the folder picker's selection event detail
 * @returns {String} the URL opening the destination folder in Documents, or null
 */
function savedLocationUrl(documentIds, pickerDetail) {
  if (!pickerDetail.folderId) {
    return null;
  }
  return getDocumentsFolderUrl(pickerDetail);
}

/**
 * Saves received attachments into the Drive in one shot. Opens the reusable Documents
 * folder picker (the very same folders-only explorer Documents uses for "change
 * location"), then, on the folder the user confirms, uploads every attachment straight
 * there — no staging drawer, no second upload click. Closing the picker without
 * choosing cancels silently.
 *
 * The picker hands back BOTH the /v1/documents folder id and the legacy addressing:
 * the ECMS drive name plus the drive-root-relative node path of the chosen folder.
 * The upload endpoint (managedocument/uploadFile/control) wants exactly that legacy
 * pair, so both are used VERBATIM — the picker's answer is authoritative, nothing is
 * re-derived, lower-cased or created on top of it.
 *
 * @param {Array} attachments the received attachments to store
 * @param {Object} messages the translated toasts: { success, error, see } — see
 *                 being the success toast's link text to the saved location
 * @returns {Promise} resolved once the picker has been opened (not once saved)
 */
export async function saveAttachmentsInDocuments(attachments, messages = {}) {
  // make the default folder exist first, so the picker opens right inside it rather
  // than at the drive root; the upload would create it too, but not as the default
  await ensureFolderPath([ATTACHMENTS_FOLDER_TITLE]);

  const onCancelled = () => cleanup();
  const onSelected = (event) => {
    cleanup();
    const detail = event.detail || {};
    // drive-root-relative node path, '' when the drive root itself was picked
    const destination = detail.relativePath ?? detail.path ?? '';
    const driveName = detail.driveName || detail.drive?.name || PERSONAL_DRIVE_NAME;
    const workspace = detail.workspace || DEFAULT_WORKSPACE;
    Promise.all(attachments.map(attachment => materialiseAttachmentAt(attachment, destination, driveName, workspace)))
      // the success toast links to the result: the stored document itself for a
      // single attachment, the destination folder for a whole set
      .then(documentIds => notify(messages.success, 'success', savedLocationUrl(documentIds, detail), messages.see))
      .catch(() => notify(messages.error, 'error'));
  };
  const cleanup = () => {
    document.removeEventListener('documents-folder-picker-selected', onSelected);
    document.removeEventListener('documents-folder-picker-cancelled', onCancelled);
  };

  // one-shot: a single pick answers a single save request, then the listeners go away
  document.addEventListener('documents-folder-picker-selected', onSelected);
  document.addEventListener('documents-folder-picker-cancelled', onCancelled);

  document.dispatchEvent(new CustomEvent('open-documents-folder-picker', {
    detail: {
      // no title on purpose: the picker localises the personal drive's display name
      defaultDrive: { name: PERSONAL_DRIVE_NAME },
      // The node name, not the title: the picker navigates by JCR node path and the
      // upload uses the picked path verbatim, so starting from the capitalised title
      // would make a second 'Mail Attachments' node next to the lower-cased one —
      // see EXO-88779.
      defaultFolder: ATTACHMENTS_FOLDER_PATH,
      workspace: DEFAULT_WORKSPACE,
    },
  }));
}

/**
 * Opens the composer on a new email carrying this attachment alone. It travels as a
 * download URL rather than as bytes: the composer already knows how to turn a URL
 * into a commons upload id, which is what the backend attaches to the message.
 *
 * @param {Object} attachment the received attachment to forward
 * @returns {void}
 */
export function forwardAttachment(attachment) {
  const mimeType = normaliseMimeType(attachment);
  document.dispatchEvent(new CustomEvent('open-email-compose-with-attachment', {
    detail: {
      attachment: {
        id: null,
        name: attachment.name,
        title: attachment.name,
        mimeType,
        mimetype: mimeType,
        size: attachment.size || 0,
        downloadUrl: getAttachmentUrl(attachment),
      },
    },
  }));
}

/**
 * Whether a received attachment is a contact card. Both signals count, either
 * alone sufficing: senders name the file .vcf with any content type their
 * client felt like, and webmails send text/vcard under generated names.
 * text/x-vcard is the pre-registration spelling old Outlook still uses.
 *
 * @param {Object} attachment the received attachment
 * @returns {Boolean} true when "Add to contacts" applies
 */
export function isVCardAttachment(attachment) {
  return (attachment?.name || '').toLowerCase().endsWith('.vcf')
    || ['text/vcard', 'text/x-vcard'].includes(normaliseMimeType(attachment));
}

/**
 * Reads the first vCard of a received attachment server-side and opens the
 * contact form prefilled with it — the same confirmation step the "add this
 * sender" flow takes, so what is kept is what the user saw and approved, and
 * the actual create keeps the ordinary path's validation and duplicate rule.
 * The server reads the FIRST card only: an emailed contact is one person, and
 * a multi-card file belongs to the contacts import.
 *
 * Errors are reported here as their own toasts — an unreadable card deserves a
 * better sentence than a generic failure — so the returned promise resolves
 * either way and the menu's fallback reporting stays quiet.
 *
 * @param {Object} attachment the received .vcf attachment
 * @param {Object} messages the translated toasts: { notVCard, error }
 * @returns {Promise} resolved once the form was asked to open, or the toast shown
 */
export function addAttachmentToContacts(attachment, messages = {}) {
  const params = new URLSearchParams({
    mailRemoteId: attachment.mailRemoteId,
    attachmentId: attachment.attachmentRemoteId,
  });
  // Same reason as getAttachmentUrl: the UID alone does not name a message. A card
  // attached to something the user sent is read from Sent or from nowhere.
  if (attachment.folder) {
    params.set('folder', attachment.folder);
  }
  return fetch(`/email-connector/rest/contacts/from-attachment?${params}`, {
    credentials: 'include',
    method: 'GET',
  }).then(resp => {
    if (resp?.ok) {
      return resp.json();
    }
    const status = resp?.status;
    return resp.text().then(code => {
      const error = new Error(code || 'Error when reading the attachment contact');
      error.status = status;
      throw error;
    });
  }).then(prefill =>
    // The listener lives in a QuickActionsGrp module a page may have defined
    // without executing — require it first, or the first click's event lands
    // on nobody (the favorites item and the profile action learned the same).
    new Promise(resolve => window.require(['SHARED/emailConnectorContactsQuickActionExtension'], () => {
      document.dispatchEvent(new CustomEvent('open-contacts-drawer', {detail: {prefill}}));
      resolve();
    }))
  ).catch(error => {
    // A 400 is the server saying "this is not a readable contact card" (or too
    // big a file wearing the name) — the one outcome worth its own sentence.
    notify(error?.status === 400 && messages.notVCard || messages.error, 'error');
  });
}
