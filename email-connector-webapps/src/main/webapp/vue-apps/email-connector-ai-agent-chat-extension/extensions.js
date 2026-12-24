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

/**
 * The "React to incoming mail" link of the automation form, under the events an
 * automation can run on: an incoming mail is none of them, the user's email filters
 * react to it (EXO-98146).
 * Registered through the AI add-on's extension point, app 'ai-agent', type
 * 'schedule-event-link'; shown to a user whose own mailbox is connected.
 */
extensionRegistry.registerExtension('ai-agent', 'schedule-event-link', {
  id: 'email-filters',
  rank: 10,
  labelKey: 'AiAgentChat.schedules.form.incomingMail',
  icon: 'fa-envelope',
  isEnabled: isMailboxConnected,
  open: openFilters,
});

/**
 * Whether the user's own mailbox is connected, read on each call: it can be connected
 * or disconnected while the page is open.
 *
 * @returns {Promise<boolean>} whether it is; rejected when the read fails, and the form
 *          then hides the link
 */
async function isMailboxConnected() {
  return !!(await getUserEmailSetting())?.connected;
}

/**
 * Opens the user's email filters over the page: in the drawer already on it, the mail
 * settings' or the opened mailbox's, else in the mailbox's app, loaded for it.
 *
 * @returns {void}
 */
function openFilters() {
  const detail = {handled: false};
  document.dispatchEvent(new CustomEvent('email-connector-open-filters-drawer', {detail}));
  if (!detail.handled) {
    window.require(['SHARED/emailConnectorQuickActionExtension'], () =>
      document.dispatchEvent(new CustomEvent('open-email-filters')));
  }
}
