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

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * The user's mail filters, as list_mail_filters returns them (EXO-98315).
 *
 * @param filters the filters, those of the mail server first, in the order they run
 * @param folders the folders a filter may move a mail to
 * @param categories the categories a filter may add or test
 * @param note what is missing from the list, in words; absent when it is complete
 */
@JsonInclude(value = Include.NON_NULL)
public record MailFilterListModel(List<MailFilterModel> filters, List<String> folders, List<String> categories, String note) {
}
