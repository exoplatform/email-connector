/**
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.model;

/**
 * What the approval card of a mail filter change shows (EXO-98315): the filter as the
 * server reads the request, never the assistant's own words about it.
 *
 * @param filter the filter to create, or the stored one to change
 * @param agreementAsked whether approving also agrees that eXo manages the user's filters
 *          on their mail server
 * @param preview how many mails already in the inbox match; null when not read, and for a
 *          filter turned off or deleted. Its sample is left out
 */
public record MailFilterCard(MailFilterModel filter, boolean agreementAsked, FilterPreview preview) {
}
