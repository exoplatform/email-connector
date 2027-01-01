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
package org.exoplatform.emailConnector.storage;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.emailConnector.dao.EmailAttachmentDAO;
import org.exoplatform.emailConnector.dao.EmailBoxDAO;
import org.exoplatform.emailConnector.entity.EmailAttachmentEntity;
import org.exoplatform.emailConnector.entity.EmailBoxEntity;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;

/**
 * Writes a draft and its files in one transaction (EXO-98726), which
 * {@link EmailBoxStorage} does not: each of its writes commits alone.
 */
@Component
public class EmailKeptDraftStorage {

  @Autowired
  private EmailBoxStorage    emailBoxStorage;

  @Autowired
  private EmailBoxDAO        emailBoxDAO;

  @Autowired
  private EmailAttachmentDAO emailAttachmentDAO;

  /**
   * Creates a draft, the rows of its files and its text, all of them or none. The text
   * names its pictures by the ids of their rows, known only here: it is asked for once
   * they are.
   *
   * @param draft the draft to create, with no attachment of its own
   * @param files its files, already in the file store, each by the key the caller names it by
   * @param body gives the text to store, from the new row id of each file by its key
   * @return those ids
   */
  @Transactional(rollbackFor = Exception.class)
  public Map<String, Long> createDraft(Email draft, Map<String, EmailAttachment> files, Function<Map<String, Long>, String> body) {
    EmailBoxEntity entity = emailBoxStorage.createRow(draft);
    Map<String, Long> newIds = new HashMap<>();
    files.forEach((key, file) -> {
      EmailAttachmentEntity row = new EmailAttachmentEntity();
      row.setEmail(entity);
      row.setName(file.getName());
      row.setMimeType(file.getMimeType());
      row.setFileId(file.getFileId());
      row.setFileSize(file.getSize());
      newIds.put(key, emailAttachmentDAO.save(row).getId());
    });
    entity.setBody(body.apply(newIds));
    emailBoxDAO.save(entity);
    return newIds;
  }
}
