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

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.emailConnector.utils.HiddenCharacters;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * One condition of a mail filter, as the filter tools take and return it (EXO-98315).
 *
 * @param field what is compared: FROM, TO, CC, ANY_RECIPIENT, SUBJECT, BODY,
 *          SUBJECT_OR_BODY, HEADER, MESSAGE_SIZE, IS_LIST, IS_AUTOMATED, HAS_ATTACHMENT
 *          or CATEGORY
 * @param operator how it is compared
 * @param value the text, address, domain, size in kilobytes or category name compared
 *          with; absent for a field that is true or false of a mail
 * @param header the header's name, for HEADER only
 */
@JsonInclude(value = Include.NON_EMPTY)
public record MailFilterConditionModel(String field, String operator, String value, String header) {

  /**
   * Strips every text, a blank one being absent, so that a card and the change it approves
   * read the same values.
   *
   * @param field as declared
   * @param operator as declared
   * @param value as declared
   * @param header as declared
   */
  public MailFilterConditionModel {
    field = StringUtils.stripToNull(field);
    operator = StringUtils.stripToNull(operator);
    value = HiddenCharacters.withoutOuterSpaces(value);
    header = StringUtils.stripToNull(header);
  }
}
