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
 * A change of the user's mail filters refused for a reason written for the assistant that
 * asked for it: what is wrong, and what to send or say instead (EXO-98315).
 */
public class MailFilterRefusedException extends IllegalArgumentException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message the reason, in words
   */
  public MailFilterRefusedException(String message) {
    super(message);
  }

  /**
   * @param message the reason, in words
   * @param cause the refusal it words
   */
  public MailFilterRefusedException(String message, Throwable cause) {
    super(message, cause);
  }
}
