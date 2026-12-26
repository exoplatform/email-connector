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
package org.exoplatform.emailConnector.exception;

/**
 * A change of a mail filter refused because the filter is no longer as the assistant read
 * it: changed, deleted, or already on or off as asked (EXO-98315).
 */
public class MailFilterOutdatedException extends MailFilterRefusedException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message the reason, in words
   */
  public MailFilterOutdatedException(String message) {
    super(message);
  }
}
