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

import { getUserEmailSetting } from '../email-connector-common/js/EmailConnectorCommonService.js';

/**
 * The approval card of send_email_draft, which names the files the draft carries: a
 * draft may carry documents the assistant attached, and the user approves every file
 * that leaves. Registered through the AI add-on's extension point, app 'ai-agent', type
 * 'tool-confirm'.
 */
extensionRegistry.registerExtension('ai-agent', 'tool-confirm', {
  id: 'send_email_draft',
  componentName: 'email-connector-ai-send-draft-confirm',
});

/*
 * The approval cards of the scheduled-send tools (EXO-91996), each value escaped: a
 * draft's subject can be a received mail's, and the card names the recipients and the
 * time the user approves.
 */
['schedule_email_draft', 'reschedule_email', 'cancel_scheduled_email'].forEach(id => extensionRegistry.registerExtension('ai-agent', 'tool-confirm', {
  id,
  componentName: 'email-connector-ai-scheduled-send-confirm',
}));

/*
 * The approval card of the mail filter tools (EXO-98315), drawn from the server's own
 * reading of the call.
 */
['create_mail_filter', 'set_mail_filter_enabled', 'delete_mail_filter'].forEach(id => extensionRegistry.registerExtension('ai-agent', 'tool-confirm', {
  id,
  componentName: 'email-connector-ai-mail-filter-confirm',
}));

/**
 * The mail icon in the header of the automation form, which opens the email filters:
 * no automation runs on an incoming mail, the user's email filters react to it
 * (EXO-98146).
 * Registered through the AI add-on's extension point, app 'ai-agent', type
 * 'schedule-form-action'; shown to a user whose own mailbox is connected.
 */
extensionRegistry.registerExtension('ai-agent', 'schedule-form-action', {
  id: 'email-filters',
  rank: 10,
  labelKey: 'AiAgentChat.schedules.form.mailFilters',
  icon: 'fa-envelope',
  isEnabled: isMailboxConnected,
  open: () => openFilters(),
});

/**
 * « Open this filter », under the answer of a turn that created a mail filter: the
 * filters open on it, and offer to apply it to the emails already in the Inbox
 * (EXO-98420).
 * Registered through the AI add-on's extension point, app 'ai-agent', type
 * 'answer-action'; a filter the mail server gave no reference to has no link.
 */
extensionRegistry.registerExtension('ai-agent', 'answer-action', {
  id: 'open-mail-filter',
  rank: 10,
  toolName: 'create_mail_filter',
  icon: 'fa-envelope',
  labelKey: 'AiAgentChat.mailFilter.open',
  namedLabelKey: 'AiAgentChat.mailFilter.open.named',
  titleOf: filter => filter.name,
  isShown: filter => !!filter.filter_id,
  // A pointer's click counts its presses in its detail; the keyboard's has 0.
  open: (filter, event) => openFilters({ref: filter.filter_id, name: filter.name, keyboard: !event?.detail}),
});

/**
 * Whether the user's own mailbox is connected, read on each call: it can be connected
 * or disconnected while the page is open.
 *
 * @returns {Promise<boolean>} whether it is; rejected when the read fails, and the form
 *          then hides the icon
 */
async function isMailboxConnected() {
  return !!(await getUserEmailSetting())?.connected;
}

/**
 * Opens the user's email filters over the page: in the drawer already on it, the mail
 * settings' or the opened mailbox's, else in the mailbox's app, loaded for it.
 *
 * @param {Object} [highlight] - the filter to show in the list, {ref, name, keyboard}
 * @returns {void}
 */
function openFilters(highlight) {
  const detail = {handled: false, highlight};
  document.dispatchEvent(new CustomEvent('email-connector-open-filters-drawer', {detail}));
  if (!detail.handled) {
    window.require(['SHARED/emailConnectorQuickActionExtension'], () =>
      document.dispatchEvent(new CustomEvent('open-email-filters', {detail: {highlight}})));
  }
}
