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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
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
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.upload.UploadService;

import io.meeds.social.category.service.CategoryLinkService;

/**
 * A message with no From header is cached with no sender, and its row is read back by
 * the search over cached mail like any other, on the shipped Liquibase changelog: a
 * blank sender column is a message of its own, not a row the search cannot read.
 */
@DataJpaTest(showSql = false)
@EnableAutoConfiguration
@Import(EmailBoxStorage.class)
@TestPropertySource(properties = { "spring.liquibase.enabled=true",
    "spring.liquibase.change-log=classpath:db/changelog/emailConnector-rdbms.db.changelog-master.xml",
    "spring.jpa.hibernate.ddl-auto=none" })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class EmailBoxNoSenderStorageTest {

  private static final String USER = "zoe";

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

  /**
   * The search over cached mail reads every row of the mailbox: the row of a message
   * with no From, whose sender column is blank, is read with no address and no name
   * of its own, and does not stop the read of the rows beside it.
   */
  @Test
  void theSearchReadsTheRowOfAMessageWithNoFrom() {
    emailBoxStorage.createEmail(mail(1L, new EmailSender("Veronika", "veronika@example.org", null, null)));
    emailBoxStorage.createEmail(mail(2L, null));

    List<Email> read = emailBoxStorage.getEmailsForSearch(USER);

    assertEquals(2, read.size());
    Email withFrom = read.stream().filter(email -> email.getMailRemoteId() == 1L).findFirst().orElseThrow();
    assertEquals("veronika@example.org", withFrom.getSender().getAddress());
    assertEquals("Veronika", withFrom.getSender().getName());
    Email withNoFrom = read.stream().filter(email -> email.getMailRemoteId() == 2L).findFirst().orElseThrow();
    assertNotNull(withNoFrom.getSender());
    assertEquals("", withNoFrom.getSender().getAddress(), "no From: no address to trust or to show");
  }

  /**
   * The light sync view carries each row's stored sender: set for a row cached with
   * one, null for a blank one, so the reconcile writes nothing for a row already blank.
   */
  @Test
  void theSyncViewCarriesTheStoredSender() {
    emailBoxStorage.createEmail(mail("gus", MailFolder.INBOX, 1L, new EmailSender("Veronika", "veronika@example.org", null, null)));
    emailBoxStorage.createEmail(mail("gus", MailFolder.INBOX, 2L, null));

    List<Email> view = emailBoxStorage.getSyncEmails("gus", MailFolder.INBOX);

    assertEquals(2, view.size());
    assertEquals("veronika@example.org",
                 view.stream().filter(email -> email.getMailRemoteId() == 1L).findFirst().orElseThrow().getSender().getAddress());
    assertNull(view.stream().filter(email -> email.getMailRemoteId() == 2L).findFirst().orElseThrow().getSender());
  }

  /**
   * A row cached with a sender whose server copy names no author is blanked, once: the
   * write is guarded by the sender being set, so a second pass writes nothing, and it
   * is scoped to the one row (owner, folder, UID): the same UID in another folder or
   * another mailbox, and the rows beside it, keep their sender.
   */
  @Test
  void aRowCachedWithASenderIsBlankedOnceAndOnlyThatRow() {
    emailBoxStorage.createEmail(mail("hal", MailFolder.INBOX, 1L, new EmailSender("Trusted", "trusted@example.org", null, null)));
    emailBoxStorage.createEmail(mail("hal", MailFolder.INBOX, 2L, new EmailSender("Alice", "alice@example.org", null, null)));
    emailBoxStorage.createEmail(mail("hal", MailFolder.SENT, 1L, new EmailSender("Hal", "hal@example.org", null, null)));
    emailBoxStorage.createEmail(mail("ivy", MailFolder.INBOX, 1L, new EmailSender("Trusted", "trusted@example.org", null, null)));

    assertTrue(emailBoxStorage.blankSender("hal", 1L, MailFolder.INBOX), "the row's sender was set and is now blank");

    assertNull(senderOf("hal", MailFolder.INBOX, 1L), "blank");
    assertEquals("alice@example.org", senderOf("hal", MailFolder.INBOX, 2L).getAddress(), "the row beside it");
    assertEquals("hal@example.org", senderOf("hal", MailFolder.SENT, 1L).getAddress(), "the same UID in another folder");
    assertEquals("trusted@example.org", senderOf("ivy", MailFolder.INBOX, 1L).getAddress(), "the same UID of another mailbox");
    assertFalse(emailBoxStorage.blankSender("hal", 1L, MailFolder.INBOX), "once: a row already blank is not written");
    assertFalse(emailBoxStorage.blankSender("hal", 99L, MailFolder.INBOX), "no such row");
  }

  /**
   * The sender the light sync view reads for a row.
   *
   * @param userId the mailbox owner
   * @param folder the folder
   * @param mailRemoteId the IMAP UID
   * @return the stored sender, null when blank
   */
  private EmailSender senderOf(String userId, String folder, long mailRemoteId) {
    return emailBoxStorage.getSyncEmails(userId, folder)
                          .stream()
                          .filter(email -> email.getMailRemoteId() == mailRemoteId)
                          .findFirst()
                          .orElseThrow()
                          .getSender();
  }

  /**
   * One cached message of the test's own mailbox.
   *
   * @param mailRemoteId the IMAP UID
   * @param sender its sender, null for a message with no From
   * @return the message to write
   */
  private Email mail(long mailRemoteId, EmailSender sender) {
    return mail(USER, MailFolder.INBOX, mailRemoteId, sender);
  }

  /**
   * One cached message.
   *
   * @param userId the mailbox owner
   * @param folder the folder key
   * @param mailRemoteId the IMAP UID
   * @param sender its sender, null for a message with no From
   * @return the message to write
   */
  private Email mail(String userId, String folder, long mailRemoteId, EmailSender sender) {
    Email email = new Email();
    email.setUserId(userId);
    email.setFolder(folder);
    email.setMailRemoteId(mailRemoteId);
    email.setMailHeaderId("<" + userId + folder + mailRemoteId + "@example.org>");
    email.setThreadId("<" + userId + folder + mailRemoteId + "@example.org>");
    email.setSender(sender);
    email.setTo(List.of(new EmailRecipient("Alice", "alice@example.org", null, false)));
    email.setSubject("Figures");
    email.setContent(new EmailContent("<p>a message</p>", null, null));
    email.setReceivedDate(new Date());
    return email;
  }
}
