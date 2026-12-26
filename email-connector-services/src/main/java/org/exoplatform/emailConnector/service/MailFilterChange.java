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
package org.exoplatform.emailConnector.service;

import org.exoplatform.emailConnector.model.EmailFilter;

/**
 * A change, read and checked.
 *
 * @param filter the filter as it becomes, or as it is for a deletion
 * @param id its id, for one eXo keeps
 * @param ref its reference, for one the mail server keeps
 * @param agreement whether approving agrees that eXo manages the server's filters
 * @param names the user's folders and categories
 */
record MailFilterChange(EmailFilter filter, Long id, String ref, boolean agreement, MailFilterNames names) {
}
