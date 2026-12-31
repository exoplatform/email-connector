/*
 * Copyright (C) 2026 eXo Platform SAS.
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

// Contributes the email connector's two actions to the chat's extension points
// (see matrix's vue-apps/matrix/js/ChatActionExtensions.js for the contract):
//
//  - ('chat', 'message-action') "Add to contacts", on a message whose attachment
//    is a vCard: reads the attachment through the context's authenticated
//    getAttachmentFile(), pushes it to the upload service, asks the server to
//    parse its FIRST card, and opens the contacts app's own add form PREFILLED —
//    the user confirms, nothing is written silently.
//
//  - ('chat', 'composer-action') "Contact", in the composer's "+" menu: opens a
//    picker over the caller's contact store, and sends the picked contact as a
//    .vcf file message through the context's sendFile() — the same upload path,
//    size gate and progress as a picked file.
//
// This module holds the two registrations. The drawers they open, and the work
// behind them, are in drawers.js, loaded at the first click.
//
// This module lives entirely in the email add-on; the chat discovers it by
// module name (its gatein <name> contains "ChatActionExtension", and it sits in
// matrixGRP so it is present wherever the chat renders). No matrix change, and
// both entries are simply absent when this add-on is not deployed.
import {loadApplication} from '../email-connector-common/js/EmailConnectorLazyLoading.js';

// What the platform reports for a .vcf varies (text/vcard, text/x-vcard,
// text/directory, or nothing at all) — so the mime is matched liberally and the
// file name settles the rest.
const VCARD_EXTENSION = '.vcf';

/**
 * Whether a chat attachment is a vCard: any vcard-ish mime type, or a .vcf
 * name whatever the mime says.
 *
 * @param {object} attachment - the context's {fileName, mimeType} attachment
 * @returns {boolean} true for a vCard
 */
function isVCardAttachment(attachment) {
  if (!attachment) {
    return false;
  }
  const mime = (attachment.mimeType || '').toLowerCase();
  const name = (attachment.fileName || '').toLowerCase();
  return mime.includes('vcard') || mime === 'text/directory' || name.endsWith(VCARD_EXTENSION);
}

/**
 * Loads the drawers, then runs one of their actions.
 *
 * @param {Function} action - called with the drawers module, returns a promise
 * @returns {void}
 */
function withDrawers(action) {
  // The contacts module too: what it waits for is then seen before the drawers' file.
  loadApplication(['SHARED/emailConnectorContactsQuickActionExtension', 'SHARED/emailConnectorChatContactDrawers'],
    (exoi18n, contacts, drawers) => action(drawers));
}

/**
 * Registers the two actions. Registering twice is safe — the registry replaces
 * an extension carrying the same id — which is what lets init() re-run freely.
 *
 * @returns {void}
 */
function registerChatActions() {
  if (typeof extensionRegistry === 'undefined' || !extensionRegistry) {
    return;
  }
  extensionRegistry.registerExtension('chat', 'message-action', {
    id: 'emailAddToContacts',
    rank: 100,
    icon: 'fas fa-address-book',
    labelKey: 'emailConnector.chat.messageAction.addToContacts.label',
    enabled: context => isVCardAttachment(context?.attachment),
    click: context => withDrawers(drawers => drawers.addToContacts(context)),
  });
  extensionRegistry.registerExtension('chat', 'composer-action', {
    id: 'emailShareContact',
    rank: 100,
    icon: 'fas fa-address-book',
    labelKey: 'emailConnector.chat.composerAction.contact.label',
    click: context => withDrawers(drawers => drawers.shareContact(context)),
  });
}

// Runs when the module is required (the chat requires every page module whose
// name contains "ChatActionExtension").
registerChatActions();

// The include resolver also calls module.init() on the required module.
export function init() {
  registerChatActions();
}
