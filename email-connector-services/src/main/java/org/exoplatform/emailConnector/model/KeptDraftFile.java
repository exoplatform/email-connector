/**
 * Copyright (C) 2027 eXo Platform SAS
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

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One file a text kept as a new draft is to carry (EXO-98726): a file of the draft the
 * text was written in, named by its {@code id}, or a file just added in the composer,
 * named by its {@code uploadId}. The name and the content type are what the composer
 * shows: a file of a draft keeps the ones it is stored with.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class KeptDraftFile {

  private Long   id;

  private String uploadId;

  private String name;

  private String mimeType;
}
