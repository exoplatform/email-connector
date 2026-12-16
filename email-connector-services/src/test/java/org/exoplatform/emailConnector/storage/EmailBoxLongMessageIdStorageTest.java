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
package org.exoplatform.emailConnector.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.emailConnector.dao.EmailBoxDAO;
import org.exoplatform.emailConnector.entity.EmailBoxEntity;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.utils.EmailThreadingUtils;
import org.exoplatform.upload.UploadService;

import io.meeds.social.category.service.CategoryLinkService;

/**
 * A mail whose Message-ID is longer than THREAD_ID (EXO-96799), written to the columns
 * the SHIPPED Liquibase changelog creates: a mocked storage accepts any length.
 */
@DataJpaTest(showSql = false)
@EnableAutoConfiguration
@Import(EmailBoxStorage.class)
@TestPropertySource(properties = { "spring.liquibase.enabled=true",
    "spring.liquibase.change-log=classpath:db/changelog/emailConnector-rdbms.db.changelog-master.xml",
    "spring.jpa.hibernate.ddl-auto=none" })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class EmailBoxLongMessageIdStorageTest {

  // As long as a whole header line may be (RFC 5322 section 2.1.1).
  private static final String LONG_ID = "<" + "a".repeat(991) + "@host>";

  @Autowired
  private EmailBoxStorage     emailBoxStorage;

  @MockitoBean
  private CategoryLinkService categoryLinkService;

  @MockitoBean
  private FileService         fileService;

  @MockitoBean
  private UploadService       uploadService;

  /**
   * The minimal Spring slice: the mail entities and their repositories, over Boot's
   * auto-configured in-memory database.
   */
  @Configuration
  @EntityScan(basePackageClasses = EmailBoxEntity.class)
  @EnableJpaRepositories(basePackageClasses = EmailBoxDAO.class)
  static class JpaSliceConfiguration {
  }

  @Test
  void theThreadIdOfALongMessageIdIsStoredAndFoundByItsReplies() {
    String userId = "long-id-stored";
    String threadId = EmailThreadingUtils.toThreadId(LONG_ID);
    emailBoxStorage.createEmail(mail(userId, 1L, LONG_ID, threadId));
    assertEquals(List.of(threadId), emailBoxStorage.getSiblingThreadIds(userId, List.of(LONG_ID)));
    emailBoxStorage.createEmail(mail(userId, 2L, "<reply@host>", threadId));
    assertEquals(2, emailBoxStorage.getEmailsByThreadId(userId, threadId, "alice@example.org").size());
    emailBoxStorage.saveThreadAiSummary(userId, threadId, "a summary", null, "agent");
    assertEquals("a summary", emailBoxStorage.getThreadAiSummary(userId, threadId).getSummary());
  }

  /**
   * Why the thread id is not the Message-ID itself: the column refuses it.
   */
  @Test
  void theColumnRefusesTheLongMessageIdAsAThreadId() {
    Email email = mail("long-id-refused", 1L, LONG_ID, LONG_ID);
    assertThrows(DataIntegrityViolationException.class, () -> emailBoxStorage.createEmail(email));
  }

  /**
   * One received message.
   *
   * @param userId the mailbox owner
   * @param mailRemoteId its UID in the inbox
   * @param messageId its Message-ID
   * @param threadId its conversation
   * @return the message to write
   */
  private Email mail(String userId, long mailRemoteId, String messageId, String threadId) {
    Email email = new Email();
    email.setUserId(userId);
    email.setFolder(MailFolder.INBOX);
    email.setMailRemoteId(mailRemoteId);
    email.setMailHeaderId(messageId);
    email.setThreadId(threadId);
    email.setSender(new EmailSender("Veronika", "veronika@example.org", null, null));
    email.setTo(List.of());
    email.setSubject("A message");
    email.setContent(new EmailContent("<p>a message</p>", null, null));
    email.setReceivedDate(new Date(1_000_000_000_000L + mailRemoteId));
    return email;
  }
}
