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

// The two drawers of the chat actions main.js registers, loaded at the first one
// the user picks. The contacts app they reuse, its components and its service, is
// a module this one depends on.
import './initComponents.js';

const VCARD_EXTENSION = '.vcf';

/**
 * Mounts the host app of the two drawers on first use — the same lazy
 * #vuetify-apps bootstrap the "+" quick action and the Documents "Send by
 * email" action use — with the contacts app's translations loaded.
 *
 * @returns {Promise<void>} resolves once the host is mounted and listening
 */
function ensureHostApp() {
  const appId = 'emailConnector-chat-extension';
  if (document.querySelector(`#${appId}`)) {
    return Promise.resolve();
  }
  const parent = document.createElement('div');
  parent.id = appId;
  document.querySelector('#vuetify-apps').appendChild(parent);
  return new Promise((resolve, reject) => window.require(['SHARED/eXoVueI18n'], exoi18n => {
    const lang = eXo.env.portal.language;
    const urls = [
      `/email-connector/i18n/locale.portlet.emailConnector.emailConnectorContacts?lang=${lang}`
    ];
    exoi18n.loadLanguageAsync(lang, urls)
      .then(i18n => mountHostApp(appId, i18n, resolve))
      .catch(error => {
        parent.remove();
        reject(error);
      });
  }));
}

/**
 * Mounts the host app, resolving once it is on the page and listening.
 *
 * Extracted from ensureHostApp so the require callback, the promise it returns
 * and the mounted hook do not stack four closures deep in one expression.
 *
 * @param {string} appId - the id the host div already carries
 * @param {object} i18n - the loaded i18n instance
 * @param {Function} onMounted - called once the app is mounted
 * @returns {object} the created Vue app
 */
function mountHostApp(appId, i18n, onMounted) {
  return Vue.createApp({
    template: `<email-connector-chat-extension-app id="${appId}" />`,
    mounted() {
      onMounted();
    },
    vuetify: Vue.prototype.vuetifyOptions,
    i18n,
  }, `#${appId}`, 'Email Connector Chat Extension');
}

/**
 * The "Add to contacts" action: the attachment's bytes, uploaded, parsed
 * server-side into the contact its first card would become, and opened in the
 * contacts app's own add form for the user to confirm.
 *
 * @param {object} context - the chat's message action context
 * @returns {Promise<void>} resolves once the prefilled form is open
 */
export async function addToContacts(context) {
  let outcome;
  try {
    const file = await context.getAttachmentFile();
    const uploadId = Vue.prototype.$uploadService.generateRandomId();
    const resolvedId = await Vue.prototype.$uploadService.upload(file, uploadId);
    const contact = await Vue.prototype.$emailConnectorContactsService.parseVCardFile(resolvedId || uploadId);
    outcome = new CustomEvent('email-chat-open-contact-form', {detail: {contact}});
  } catch (error) {
    console.error('The chat attachment could not be read as a contact card', error);
    outcome = new CustomEvent('email-chat-contact-error', {detail: {code: 'emailConnector.contacts.chat.addToContacts.error'}});
  }
  await ensureHostApp();
  document.dispatchEvent(outcome);
}

/**
 * The "Contact" composer action: the picker over the caller's store, then the
 * picked contact sent as a .vcf file message through the chat's own sendFile —
 * the vCard text is the server's, the very card the QR code encodes.
 *
 * @param {object} context - the chat's composer action context
 * @returns {Promise<void>} resolves once the picker is open
 */
export async function shareContact(context) {
  await ensureHostApp();
  document.dispatchEvent(new CustomEvent('email-chat-open-contact-picker', {
    detail: {
      onSelect: contact => sendContactCard(contact, context),
    },
  }));
}

/**
 * Sends one picked contact into the room as a .vcf file message.
 *
 * @param {object} contact - the picked contact
 * @param {object} context - the chat's composer action context
 * @returns {Promise<void>} resolves once the file message is sent
 */
async function sendContactCard(contact, context) {
  try {
    const vcard = await Vue.prototype.$emailConnectorContactsService.getContactVCard(contact.id);
    // The card travels under the person's name; characters a filesystem or the
    // mime layer could choke on become spaces.
    const name = (contact.displayName || contact.primaryEmail || 'contact')
      .replace(/[\\/:*?"<>|]/g, ' ').replace(/\s+/g, ' ').trim();
    const file = new File([vcard], `${name}${VCARD_EXTENSION}`, {type: 'text/vcard'});
    await context.sendFile(file);
  } catch (error) {
    console.error('The contact could not be sent into the chat', error);
    document.dispatchEvent(new CustomEvent('email-chat-contact-error', {detail: {code: 'emailConnector.contacts.chatPicker.send.error'}}));
  }
}
