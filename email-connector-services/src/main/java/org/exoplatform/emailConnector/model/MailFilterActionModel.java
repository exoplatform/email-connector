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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

/**
 * One action of a mail filter, as the filter tools take and return it (EXO-98315). The
 * assistant is not one of them: it is the filter's own instruction.
 *
 * @param type MOVE_TO_FOLDER, ADD_CATEGORY, MARK_READ, STAR, MARK_JUNK, DELETE, NOTIFY or
 *          FORWARD
 * @param folder the folder's name, for MOVE_TO_FOLDER
 * @param category the category's name, for ADD_CATEGORY
 * @param address the confirmed address a copy goes to, for FORWARD
 */
@JsonInclude(value = Include.NON_EMPTY)
public record MailFilterActionModel(String type, String folder, String category, String address) {

  /**
   * Strips every text, a blank one being absent, so that a card and the change it approves
   * read the same values.
   *
   * @param type as declared
   * @param folder as declared
   * @param category as declared
   * @param address as declared
   */
  public MailFilterActionModel {
    type = StringUtils.stripToNull(type);
    folder = StringUtils.stripToNull(folder);
    category = StringUtils.stripToNull(category);
    address = StringUtils.stripToNull(address);
  }
}
