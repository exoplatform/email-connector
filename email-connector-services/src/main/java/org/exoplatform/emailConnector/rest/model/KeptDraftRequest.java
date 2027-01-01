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
package org.exoplatform.emailConnector.rest.model;

import java.util.List;

import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.KeptDraftFile;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A text to keep as a new draft with its files (EXO-98726): the draft to create, under
 * the local id its client chose, the draft the text was written in, null when it had
 * none, and the files it showed.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class KeptDraftRequest {

  private Email               draft;

  private String              sourceDraftLocalId;

  private List<KeptDraftFile> files;
}
