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

/**
 * What an assistant's change of the user's mail filters would do, as the server reads the
 * call. Changes nothing.
 *
 * @param {string} toolName - the tool called: create_mail_filter, set_mail_filter_enabled
 *          or delete_mail_filter
 * @param {object} toolInput - its arguments
 * @returns {Promise<object>} the filter, whether the user's agreement is asked and how
 *          many mails match
 */
export function getMailFilterCard(toolName, toolInput) {
  return fetch(`/email-connector/rest/email-box/filters/card/${encodeURIComponent(toolName)}`, {
    method: 'POST',
    credentials: 'include',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(toolInput),
  }).then(resp => {
    if (!resp?.ok) {
      throw new Error('The mail filter could not be read');
    }
    return resp.json();
  });
}
