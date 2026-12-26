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
 *          many mails match; refused with an error whose `outdated` tells that the filter
 *          is no longer as the assistant read it
 */
export function getMailFilterCard(toolName, toolInput) {
  return post(toolName, toolInput).then(resp => resp.json());
}

/**
 * Records that the user agrees that eXo manages the filters on their mail server, as they
 * confirm the card that asks for it.
 *
 * @param {string} toolName - the tool called
 * @param {object} toolInput - its arguments
 * @returns {Promise<Response>} resolved once recorded
 */
export function agreeToMailFilter(toolName, toolInput) {
  return post(toolName, toolInput, '/agreement');
}

/**
 * @param {string} toolName - the tool called
 * @param {object} toolInput - its arguments
 * @param {string} [path] - what is asked about the call; its card by default
 * @returns {Promise<Response>} the answer
 */
function post(toolName, toolInput, path = '') {
  return fetch(`/email-connector/rest/email-box/filters/card/${encodeURIComponent(toolName)}${path}`, {
    method: 'POST',
    credentials: 'include',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(toolInput),
  }).then(resp => {
    if (!resp?.ok) {
      const error = new Error('The mail filter could not be read');
      error.outdated = resp?.status === 409;
      throw error;
    }
    return resp;
  });
}
