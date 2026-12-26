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

// The actions of a received attachment are themselves extensions, so that another
// add-on contributes one without this app knowing about it. Registered here rather
// than by the menu component: they exist as soon as the app is loaded, and other
// add-ons can look the point up before any mail is opened.
import './js/EmailConnectorAttachmentActions.js';
import { searchFromUrl } from './js/EmailConnectorMailBoxSearchCriteria.js';

extensionRegistry.registerExtension('QuickAction', 'Extension', {
  id: 'email',
  icon: 'fa-envelope',
  name: 'quickActions.email.name',
  description: 'quickActions.email.description',
  click: () => {
    window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n));
  },
});

/*
 * Whether the Documents add-on is deployed. The whole picker (paperclip + drawer)
 * is provided by Documents at runtime, exactly like the activity composer: when the
 * add-on is absent nothing is registered and the button never appears (a native
 * <v-file-input> fallback handles uploads instead). No compile/gatein dependency.
 */
function isDocumentsDeployed() {
  return extensionRegistry.loadExtensions('RichEditor', 'ckeditor-extensions').some(ext => ext.id === 'attachFile')
    || !!Vue.prototype.$attachmentService;
}

/*
 * Adds an "attach file" button to the email CKEditor (ck-editor-type="email") only
 * when Documents is deployed. The enabled() gate lets the button show without forcing
 * use-extra-plugins on the editor (which would pull unrelated global plugins), and
 * getExtension() registers our dedicated plugin lazily once CKEDITOR is loaded.
 */
extensionRegistry.registerExtension('RichEditor', 'ckeditor-extensions-email', {
  id: 'attachEmailFile',
  rank: 30,
  enabled: () => isDocumentsDeployed(),
  getExtension: () => {
    if (window.CKEDITOR) {
      CKEDITOR.plugins.addExternal('attachEmailFile', '/email-connector/ckeditor/attachEmailFile/', 'plugin.js');
    }
    return {
      extraPlugin: 'attachEmailFile',
      extraToolbarItem: 'attachEmailFile',
    };
  },
});

/*
 * Makes the pictures in a message resizable, by giving the email editor CKEditor's
 * image widget.
 *
 * RichEditor removes the plain 'image' plugin for every editor type and adds nothing
 * in its place, so an <img> in the body is inert: no handles, no way to make a
 * screenshot smaller than the width it was captured at. Notes solves this by listing
 * image2 in its own editor configuration; the email editor has no such file, and this
 * extension point is how it says the same thing.
 *
 * image2 rather than image: it is the widget version, it is what notes already runs,
 * and it writes width and height as ATTRIBUTES on the img -- which is the one form of
 * sizing mail clients agree on. A style would be dropped by Outlook.
 */
/*
 * The signature editor is its own type, and a deliberately bare one.
 *
 * It shares none of the composer's editing furniture: a signature has nothing to
 * attach, nothing to dictate and nobody to mention, and every one of those buttons was
 * showing up in a drawer four fields tall. A separate type drops them by simply never
 * asking -- the attach button is registered for the composer's type alone, and the AI
 * toolbar items resolve their bindings per editor type and find none for this one.
 *
 * It also has no image plugin, on purpose. CKEditor's image widget brought handles for
 * resizing and a drag that fought the browser's own at every turn: the picture could
 * only be moved from a handle nobody finds, a native drag pasted the image's address
 * into the signature as words, and each fix uncovered the next. A signature needs
 * neither. The size is decided in the cropper, where the picture is chosen, and the
 * position by inserting it at the cursor -- both of which do the same thing every
 * time. The img tag itself is safe without any of it: RichEditor turns CKEditor's
 * content filter off (allowedContent: true), so nothing strips it.
 *
 * uploadwidget goes, though: nothing here uploads by drop or paste, and left in it
 * treats a picture being moved as a new file and inserts a second copy.
 */
extensionRegistry.registerExtension('RichEditor', 'ckeditor-extensions-emailSignature', {
  id: 'emailSignatureBareEditor',
  rank: 40,
  enabled: () => true,
  getExtension: () => ({
    removePlugin: 'uploadwidget',
  }),
});

extensionRegistry.registerExtension('RichEditor', 'ckeditor-extensions-email', {
  id: 'attachEmailFile',
  rank: 30,
  enabled: () => isDocumentsDeployed(),
  getExtension: () => {
    if (window.CKEDITOR) {
      CKEDITOR.plugins.addExternal('attachEmailFile', '/email-connector/ckeditor/attachEmailFile/', 'plugin.js');
    }
    return {
      extraPlugin: 'attachEmailFile',
      extraToolbarItem: 'attachEmailFile',
    };
  },
});

/*
 * Makes the pictures in a message resizable, by giving the email editor CKEditor's
 * image widget.
 *
 * RichEditor removes the plain 'image' plugin for every editor type and adds nothing
 * in its place, so an <img> in the body is inert: no handles, no way to make a
 * screenshot smaller than the width it was captured at. Notes solves this by listing
 * image2 in its own editor configuration; the email editor has no such file, and this
 * extension point is how it says the same thing.
 *
 * image2 rather than image: it is the widget version, it is what notes already runs,
 * and it writes width and height as ATTRIBUTES on the img -- which is the one form of
 * sizing mail clients agree on. A style would be dropped by Outlook.
 */
extensionRegistry.registerExtension('RichEditor', 'ckeditor-extensions-email', {
  id: 'emailResizableImages',
  rank: 40,
  // Unconditional, unlike the attach button above: this needs no other add-on, and an
  // extension without an enabled() is filtered out unless the editor asks for extra
  // plugins, which this one does not.
  enabled: () => true,
  getExtension: () => ({
    extraPlugin: 'image2',
  }),
});

/*
 * Opens the mailbox on one given message, from anywhere in the platform: the global
 * Favorites drawer uses it to hand over a favorited mail, and any other add-on can do
 * the same without knowing how this app is mounted.
 *
 * The reader is the mailbox's own — the conversation, its attachments and its replies —
 * rather than a second, poorer copy of it living elsewhere. It costs nothing on a page
 * where nobody opens a mail: this listener is all that is loaded, and the app itself is
 * only built on the first open, exactly like the quick action.
 *
 * detail: {mailRemoteId} — the IMAP UID of the message to open.
 */
document.addEventListener('open-email-box-mail', event => {
  // The whole payload travels: a UID alone is not enough to find a message. UIDs are
  // per-folder, and a message the caller found on the server may not be in the local
  // cache at all -- both of which the mailbox knows how to handle, and neither of
  // which the caller should have to.
  const opening = event?.detail || {};
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, opening));
});

/*
 * Opens the mailbox on a search, from anywhere in the platform: the entry in the
 * platform's unified search uses it to hand over the term the user typed there.
 *
 * The global search only looks at the mail this add-on holds locally, so that no
 * search in the platform waits on IMAP. This is the way through to the rest: the
 * mailbox's own search field, which reaches the whole mailbox and says what it found.
 *
 * detail: {term} — the text to search for.
 */
document.addEventListener('open-email-box-search', event => {
  const searchTerm = event?.detail?.term;
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, {searchTerm}));
});

/*
 * Opens the forwarding drawer, from anywhere in the platform: the web notification of a
 * forwarding change uses it (EXO-90656) -- the drawer the mailbox band's Manage opens,
 * mounted in this app, without opening the mailbox behind it.
 */
document.addEventListener('open-email-forwarding', () => {
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, {forwarding: true}));
});

/*
 * Opens the filters drawer on its list, from anywhere in the platform: the mail icon
 * of the AI assistant's automation form uses it (EXO-98146) -- the drawer the Settings
 * row opens, mounted in this app, without opening the mailbox behind it.
 */
document.addEventListener('open-email-filters', event => {
  // the filter to show in the list, when the sender names one (EXO-98420)
  const highlight = event.detail?.highlight || null;
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, {filters: true, highlight}));
});

/*
 * Opens the "Mailbox sharing" drawer on its "Shared with me" tab, from anywhere in the
 * platform: the web notification of a mailbox shared with the user uses it (EXO-90830)
 * -- the drawer the mailbox switcher's "Manage shared mailboxes" opens, where a waiting
 * invitation is listed first, mounted in this app, without opening the mailbox behind it.
 */
document.addEventListener('open-email-shared-with-me', () => {
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, {sharedWithMe: true}));
});

/*
 * Opens the mailbox on one of its built-in folders or views, from anywhere in the
 * platform: the web notification of a scheduled mail uses it to open the Scheduled
 * view (EXO-90434), or Sent for a mail that went out without its owner copy (EXO-90595);
 * the waiting-suggestions digest to open the Suggestions view (EXO-90851).
 *
 * detail: {folder} -- the folder key, SCHEDULED for the Scheduled view, SUGGESTIONS for
 * the Suggestions view.
 */
document.addEventListener('open-email-box-folder', event => {
  const folder = event?.detail?.folder;
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, {folder}));
});

/*
 * Opens the mailbox on a mailbox somebody shared with the user, from anywhere in the
 * platform: the web notification of new mail there uses it (EXO-90553). What the
 * mailbox= deep link below does on a page load, without one.
 *
 * detail: {mailbox} -- the delegation id of the shared mailbox.
 */
document.addEventListener('open-email-box-mailbox', event => {
  const mailbox = event?.detail?.mailbox;
  window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, mailbox ? {mailbox: String(mailbox)} : null));
});

/**
 * What a mailbox URL asks to open: one mail when it names one, else the mailbox.
 *
 * A mail's permanent link lands here as ?openEmailBox=true&mailRemoteId=<uid>&folder=<key>
 * (EmailPermanentLinkPlugin). The parameters are data from the address bar, so they are
 * validated and nothing is rendered from them: a UID is digits, a folder one of the keys
 * the reader can open a mail from outside with. Anything else opens the mailbox alone.
 * Whose mail it is needs no check here: the reader fetches it as the viewer, so the link
 * opens nothing of somebody else's.
 *
 * @param {URLSearchParams} urlParams the page's query parameters
 * @returns {Object} the opening payload: {mailRemoteId, folder}, or {} for the mailbox
 */
function openingFromUrl(urlParams) {
  const mailRemoteId = urlParams.get('mailRemoteId');
  const folder = urlParams.get('folder') || 'INBOX';
  const knownFolder = /^(INBOX|SENT|ARCHIVE|ALL_MAIL|TRASH|JUNK|CUSTOM:\d{1,18})$/.test(folder);
  if (!/^\d{1,18}$/.test(mailRemoteId || '') || !knownFolder) {
    return {};
  }
  return {mailRemoteId: Number(mailRemoteId), folder};
}

if (document.readyState === 'complete' || document.readyState === 'interactive') {
  const urlParams = new URLSearchParams(window.location.search);
  const shouldOpenEmailBox = urlParams.get('openEmailBox') === 'true';
  if (shouldOpenEmailBox) {
    // mailbox=<delegationId> opens a mailbox somebody shared with the user -- the
    // mailbox= deep link the notifications carry (delegation plan 7.4): the switcher is
    // on it, and its band shows, before its list has loaded.
    let opening = openingFromUrl(urlParams);
    const mailbox = urlParams.get('mailbox');
    // search=, searchFrom=, searchAfter=... open the mailbox on a search, the address the
    // mailbox writes while one runs, so it can be reloaded or shared (EXO-90838).
    const search = !opening.mailRemoteId && searchFromUrl(urlParams);
    if (urlParams.get('forwarding') === 'true') {
      // forwarding=true opens the forwarding drawer: the link a forwarding
      // notification carries by mail and push (EXO-90656).
      opening = {forwarding: true};
    } else if (urlParams.get('sharedWithMe') === 'true') {
      // sharedWithMe=true opens the sharing drawer on "Shared with me": the link a
      // shared-mailbox invitation carries by mail and push (EXO-90830). Opening it
      // answers nothing -- the user does, on the drawer.
      opening = {sharedWithMe: true};
    } else if (search) {
      opening = search;
    } else if (mailbox) {
      opening.mailbox = mailbox;
    } else if (!opening.mailRemoteId && /^(INBOX|SENT|ARCHIVE|ALL_MAIL|TRASH|JUNK|DRAFTS|SCHEDULED|SUGGESTIONS|CUSTOM:\d{1,18})$/.test(urlParams.get('folder') || '')) {
      // folder=<key> alone opens that folder: the link a mail filter's notification
      // carries by mail and push when it names no mail (EXO-90654), SUGGESTIONS the
      // Suggestions view, the link of the waiting-suggestions digest (EXO-90851),
      // DRAFTS the drafts an assistant prepared (EXO-91674), and SCHEDULED the mails
      // an assistant scheduled (EXO-91996).
      opening.folder = urlParams.get('folder');
    }
    window.require(['SHARED/eXoVueI18n', 'PORTLET/email-connector/EmailConnectorUserSetting'], exoi18n => initConnectorsMailBox(exoi18n, opening));
  }
}

async function initConnectorsMailBox(exoi18n, opening) {
  const appId = 'emailConenctor-mailBox-quick-actions';
  if (!document.querySelector(`#${appId}`)) {
    const parent = document.createElement('div');
    parent.id = appId;
    document.querySelector('#vuetify-apps').appendChild(parent);
    await initConnectorsDrawerApp(appId, exoi18n, eXo.env.portal.maxFileSize);
  }
  // No payload simply means "just open the mailbox", which is what the quick action
  // does; a payload says what to open it on.
  document.dispatchEvent(new CustomEvent('quick-action-mailBox-drawer', {detail: opening || {}}));
}

function initConnectorsDrawerApp(appId, exoi18n) {
  const lang = eXo.env.portal.language;
  const urls = [
    `/email-connector/i18n/locale.portlet.emailConnector.emailConnectorUserSetting?lang=${lang}`,
    `/email-connector/i18n/locale.portlet.emailConnector.emailConnectorMailBox?lang=${lang}`
  ];
  //const url = '';
  return new Promise(resolve => exoi18n.loadLanguageAsync(lang, urls)
    .then(i18n => Vue.createApp({
      template: `
        <email-connector-mail-box-app
          id="${appId}"
          />
      `,
      mounted() {
        document.dispatchEvent(new CustomEvent('hideTopBarLoading'));
        resolve();
      },
      vuetify: Vue.prototype.vuetifyOptions,
      i18n,
    }, `#${appId}`, 'Email Connector Quick Action')));
}