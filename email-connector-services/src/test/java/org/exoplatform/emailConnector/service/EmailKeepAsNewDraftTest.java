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
package org.exoplatform.emailConnector.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.emailConnector.dao.EmailAttachmentDAO;
import org.exoplatform.emailConnector.dao.EmailBoxDAO;
import org.exoplatform.emailConnector.dao.EmailOrphanFileDAO;
import org.exoplatform.emailConnector.entity.EmailAttachmentEntity;
import org.exoplatform.emailConnector.entity.EmailBoxEntity;
import org.exoplatform.emailConnector.entity.EmailOrphanFileEntity;
import org.exoplatform.emailConnector.model.DraftState;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailAttachment;
import org.exoplatform.emailConnector.model.EmailContent;
import org.exoplatform.emailConnector.model.KeptDraft;
import org.exoplatform.emailConnector.model.KeptDraftFile;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.provider.EmailCredentialsResolver;
import org.exoplatform.emailConnector.storage.EmailBoxStorage;
import org.exoplatform.emailConnector.storage.EmailKeptDraftStorage;
import org.exoplatform.emailConnector.storage.EmailReadReceiptAnswerStorage;
import org.exoplatform.emailConnector.storage.EmailScheduledSendStorage;
import org.exoplatform.emailConnector.storage.EmailSyncStateStorage;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

import io.meeds.social.category.model.CategoryObject;
import io.meeds.social.category.service.CategoryLinkService;
import io.meeds.social.category.service.CategoryService;

/**
 * A text kept as a new draft with its files (EXO-98726), through the real service and
 * storage over the shipped changelog, outside any transaction as a request is: what is
 * asserted is what the tables hold once the call is over.
 */
@DataJpaTest(showSql = false)
@EnableAutoConfiguration
@Import({ EmailBoxStorage.class, EmailKeptDraftStorage.class, EmailBoxService.class })
@TestPropertySource(properties = { "spring.liquibase.enabled=true",
    "spring.liquibase.change-log=classpath:db/changelog/emailConnector-rdbms.db.changelog-master.xml",
    "spring.jpa.hibernate.ddl-auto=none" })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class EmailKeepAsNewDraftTest {

  private static final String               USER   = "alice";

  private static final String               SOURCE = "source-draft";

  @Autowired
  private EmailBoxService                   emailBoxService;

  @Autowired
  private EmailBoxStorage                   emailBoxStorage;

  @Autowired
  private EmailBoxDAO                       emailBoxDao;

  @Autowired
  private EmailOrphanFileDAO                emailOrphanFileDAO;

  @MockitoSpyBean
  private EmailAttachmentDAO                emailAttachmentDAO;

  @MockitoBean
  private FileService                       fileService;

  @MockitoBean
  private UploadService                     uploadService;

  @MockitoBean
  private UserEmailSettingService           userEmailSettingService;

  @MockitoBean
  private EmailConnectorService             emailConnectorService;

  @MockitoBean
  private SenderLogoWebSocketService        senderLogoWebSocketService;

  @MockitoBean
  private CategoryLinkService               categoryLinkService;

  @MockitoBean
  private IdentityManager                   identityManager;

  @MockitoBean
  private EmailFavoriteService              emailFavoriteService;

  @MockitoBean
  private EmailFolderService                emailFolderService;

  @MockitoBean
  private EmailDelegationService            emailDelegationService;

  @MockitoBean
  private EmailDmarcVerdictBackfillService  emailDmarcVerdictBackfillService;

  @MockitoBean
  private CategoryService                   categoryService;

  @MockitoBean
  private EmailSignatureService             emailSignatureService;

  @MockitoBean
  private SettingService                    settingService;

  @MockitoBean
  private EmailSyncStateStorage             emailSyncStateStorage;

  @MockitoBean
  private ListenerService                   listenerService;

  @MockitoBean
  private EmailCredentialsResolver          emailCredentialsResolver;

  @MockitoBean
  private ApplicationEventPublisher         eventPublisher;

  @MockitoBean
  private EmailScheduledSendStorage         emailScheduledSendStorage;

  @MockitoBean
  private SmtpTransmitter                   smtpTransmitter;

  @MockitoBean
  private EmailReadReceiptAnswerStorage     readReceiptAnswerStorage;

  @TempDir
  private Path                              uploads;

  private final Map<Long, FileItem>         files  = new HashMap<>();

  private long                              nextFileId = 100L;

  private MockedStatic<CommonsUtils>        commonsUtils;

  /**
   * The minimal Spring slice: this add-on's entities and repositories.
   */
  @Configuration
  @EntityScan(basePackageClasses = EmailBoxEntity.class)
  @EnableJpaRepositories(basePackageClasses = EmailBoxDAO.class)
  static class JpaSliceConfiguration {
  }

  @BeforeEach
  void setUp() throws Exception {
    emailAttachmentDAO.deleteAll();
    emailBoxDao.deleteAll();
    emailOrphanFileDAO.deleteAll();
    commonsUtils = mockStatic(CommonsUtils.class);
    commonsUtils.when(() -> CommonsUtils.getService(UploadService.class)).thenReturn(uploadService);
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailConnectorId("1");
    setting.setEmailAddress("alice@example.org");
    when(userEmailSettingService.getUserEmailSetting(anyString())).thenReturn(setting);
    when(userEmailSettingService.canConnect(anyLong(), anyString())).thenReturn(true);
    when(fileService.writeFile(any())).thenAnswer(invocation -> {
      FileItem written = invocation.getArgument(0);
      long id = nextFileId++;
      written.getFileInfo().setId(id);
      files.put(id, written);
      return written;
    });
    when(fileService.getFile(anyLong())).thenAnswer(invocation -> files.get(invocation.<Long> getArgument(0)));
  }

  @AfterEach
  void tearDown() {
    commonsUtils.close();
  }

  /**
   * The draft appears with its text and all its files, each a copy of its own, the
   * picture of the text pointing at its copy; the draft they come from does not change.
   */
  @Test
  void theTextIsKeptWithAllItsFiles() throws Exception {
    long report = attach(USER, SOURCE, "report.pdf", "report");
    long photo = attach(USER, SOURCE, "photo.png", "photo");
    Email before = emailBoxStorage.getDraftByLocalId(USER, SOURCE);
    String id = newId();

    KeptDraft kept = keep(id, "<p>mine</p>" + picture(SOURCE, photo), SOURCE, List.of(file(report)));

    assertEquals(List.of(), kept.getNotKept());
    Email stored = emailBoxStorage.getDraftByLocalId(USER, id);
    assertEquals(stored.getContent().getBody(), kept.getDraft().getContent().getBody());
    assertEquals(2, kept.getDraft().getContent().getAttachments().size());
    EmailAttachment reportCopy = copy(stored, "report.pdf");
    EmailAttachment photoCopy = copy(stored, "photo.png");
    assertEquals("<p>mine</p>" + picture(id, photoCopy.getId()), stored.getContent().getBody());
    assertEquals(Map.of(String.valueOf(report), reportCopy.getId(), String.valueOf(photo), photoCopy.getId()), kept.getCopies());
    assertTrue(stored.getContent().isHtml());
    assertArrayEquals("report".getBytes(), files.get(reportCopy.getFileId()).getAsByte());
    assertEquals(6L, reportCopy.getSize());
    assertEquals("application/pdf", reportCopy.getMimeType());
    assertEquals(DraftState.LOCAL_ONLY, stored.getDraftState());
    assertEquals(1L, stored.getDraftRevision());
    Email after = emailBoxStorage.getDraftByLocalId(USER, SOURCE);
    assertEquals(before.getDraftRevision(), after.getDraftRevision());
    assertEquals(2, after.getContent().getAttachments().size());
    assertNotEquals(copy(after, "report.pdf").getFileId(), reportCopy.getFileId());
    verify(senderLogoWebSocketService).draftChanged(USER, id, 1L);
  }

  /**
   * A write that fails at the second file leaves no draft and no file row, and the copies
   * made are recorded as unused.
   */
  @Test
  void aWriteThatFailsHalfWayKeepsNothing() throws Exception {
    long first = attach(USER, SOURCE, "a.pdf", "a");
    long second = attach(USER, SOURCE, "b.pdf", "b");
    String id = newId();
    doThrow(new IllegalStateException("database down")).when(emailAttachmentDAO)
                                                       .save(argThat(row -> row != null
                                                           && "b.pdf".equals(row.getName())));

    assertThrows(RuntimeException.class, () -> keep(id, "mine", SOURCE, List.of(file(first), file(second))));

    assertNull(emailBoxStorage.getDraftByLocalId(USER, id));
    assertEquals(1, emailBoxDao.count());
    assertEquals(2, emailAttachmentDAO.count());
    assertEquals(List.of(102L, 103L),
                 emailOrphanFileDAO.findAll().stream().map(EmailOrphanFileEntity::getFileId).sorted().toList());
  }

  /**
   * A copy the file store does not take keeps nothing either, and the upload is left for
   * the next try.
   */
  @Test
  void aCopyTheFileStoreRefusesKeepsNothing() throws Exception {
    long first = attach(USER, SOURCE, "a.pdf", "a");
    String upload = upload("b.pdf", 1);
    String id = newId();
    doReturn(null).when(fileService).writeFile(any());

    List<KeptDraftFile> asked = List.of(file(first), new KeptDraftFile(null, upload, "b.pdf", "application/pdf"));
    assertThrows(IllegalStateException.class, () -> keep(id, "mine", SOURCE, asked));

    assertNull(emailBoxStorage.getDraftByLocalId(USER, id));
    verify(uploadService, never()).removeUploadResource(anyString());
  }

  /**
   * A copy refused after another was taken: the one taken is recorded as unused.
   */
  @Test
  void aCopyRefusedAfterAnotherLeavesTheFirstRecorded() throws Exception {
    long first = attach(USER, SOURCE, "a.pdf", "a");
    long second = attach(USER, SOURCE, "b.pdf", "b");
    String id = newId();
    doReturn(null).when(fileService).writeFile(argThat(file -> file != null && "b.pdf".equals(file.getFileInfo().getName())));

    assertThrows(IllegalStateException.class, () -> keep(id, "mine", SOURCE, List.of(file(first), file(second))));

    assertNull(emailBoxStorage.getDraftByLocalId(USER, id));
    assertEquals(List.of(102L), emailOrphanFileDAO.findAll().stream().map(EmailOrphanFileEntity::getFileId).toList());
  }

  /**
   * Asked again under the same id, the draft is answered as it stands, whatever is asked now
   * and whoever wrote it since. Two files of one name are told apart by their sizes.
   */
  @Test
  void askedAgainTheDraftIsAnsweredAsItStands() throws Exception {
    long small = attach(USER, SOURCE, "same.pdf", "a");
    long large = attach(USER, SOURCE, "same.pdf", "aaaa");
    String id = newId();
    KeptDraft first = keep(id, "one", SOURCE, List.of(file(small), file(large)));
    Email edit = emailBoxStorage.getDraftByLocalId(USER, id);
    edit.setDraftRevision(2L);
    edit.setContent(new EmailContent("somebody else's"));
    emailBoxStorage.saveDraft(edit);

    KeptDraft second = keep(id, "two", SOURCE, List.of(file(large), file(small)));

    assertEquals("somebody else's", second.getDraft().getContent().getBody());
    assertEquals("somebody else's", emailBoxStorage.getDraftByLocalId(USER, id).getContent().getBody());
    assertEquals(2L, second.getDraft().getDraftRevision());
    assertEquals(first.getCopies(), second.getCopies());
  }

  /**
   * A file known to be too large is not read, and one larger than its row says is still left
   * out; no other service is asked inside the write transaction.
   */
  @Test
  void aFileIsWeighedBeforeItIsReadAndAfter() throws Exception {
    int max = EmailBoxService.MAX_OUTGOING_ATTACHMENTS_MB * 1024 * 1024;
    long known = emailBoxStorage.copyDraftAttachment(USER, sourceDraft(), "known.zip", "application/zip", new byte[max + 1]).getId();
    long lying = emailBoxStorage.copyDraftAttachment(USER, SOURCE, "lying.zip", "application/zip", new byte[max + 1]).getId();
    EmailAttachmentEntity row = emailAttachmentDAO.findByIdAndDraftLocalIdAndUserId(lying, SOURCE, USER).orElseThrow();
    row.setFileSize(1L);
    emailAttachmentDAO.save(row);
    Long knownFile = emailBoxStorage.getDraftAttachment(USER, SOURCE, known).getFileId();
    when(categoryLinkService.getLinkedIds(any(CategoryObject.class))).thenAnswer(invocation -> {
      assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "asked inside the transaction");
      return List.of();
    });

    KeptDraft kept = keep(newId(), "mine", SOURCE, List.of(file(known), file(lying)));

    assertEquals(List.of("known.zip", "lying.zip"), kept.getNotKept());
    verify(fileService, never()).getFile(knownFile);
  }

  /**
   * More files than one request may name is refused, and nothing is stored.
   */
  @Test
  void tooManyFilesAreRefused() {
    List<KeptDraftFile> asked = LongStream.rangeClosed(0, EmailBoxService.MAX_KEPT_FILES)
                                          .mapToObj(EmailKeepAsNewDraftTest::file)
                                          .toList();

    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> keep(newId(), "mine", null, asked));

    assertEquals("emailConnector.drafts.keep.tooManyFiles", refused.getMessage());
    assertEquals(0, emailBoxDao.count());
  }

  /**
   * A file that cannot be read, and one whose row is gone, are named; the text and the
   * others are kept, and a missing picture is taken off the text, alone.
   */
  @Test
  void aFileThatCannotBeReadIsNamedAndTheRestIsKept() throws Exception {
    long good = attach(USER, SOURCE, "good.pdf", "good");
    long unreadable = attach(USER, SOURCE, "lost.pdf", "lost");
    files.remove(copy(emailBoxStorage.getDraftByLocalId(USER, SOURCE), "lost.pdf").getFileId());
    String elsewhere = "<img src=\"https://example.org/logo.png\">";
    String id = newId();

    KeptDraft kept = keep(id,
                          "a" + picture(SOURCE, 999_999L) + "b" + elsewhere,
                          SOURCE,
                          List.of(file(good), file(unreadable), new KeptDraftFile(888_888L, null, "gone.pdf", null)));

    assertEquals(List.of("lost.pdf", "gone.pdf", "image"), kept.getNotKept());
    Email stored = emailBoxStorage.getDraftByLocalId(USER, id);
    assertEquals(List.of("good.pdf"), names(stored));
    assertEquals("ab" + elsewhere, stored.getContent().getBody());
  }

  /**
   * Only the files of the caller's own draft are copied: neither another user's, named with
   * their draft, nor a file of another draft than the one named.
   */
  @Test
  void onlyTheCallersOwnFilesAreCopied() throws Exception {
    long theirs = attach("mallory", "their-draft", "secret.pdf", "secret");
    long other = attach(USER, "other-draft", "other.pdf", "other");
    attach(USER, SOURCE, "mine.pdf", "mine");
    String first = newId();
    String second = newId();

    KeptDraft fromTheirs = keep(first, picture("their-draft", theirs), "their-draft", List.of(file(theirs)));
    KeptDraft fromMine = keep(second, "mine", SOURCE, List.of(file(theirs), file(other)));

    assertEquals(List.of("shown"), fromTheirs.getNotKept());
    assertEquals(List.of(), names(emailBoxStorage.getDraftByLocalId(USER, first)));
    assertEquals("", emailBoxStorage.getDraftByLocalId(USER, first).getContent().getBody());
    assertEquals(List.of("shown", "shown"), fromMine.getNotKept());
    assertEquals(List.of(), names(emailBoxStorage.getDraftByLocalId(USER, second)));
  }

  /**
   * What the client says a draft's attachments are is not stored: the files are those
   * copied here.
   */
  @Test
  void theAttachmentsTheClientWritesInTheDraftAreIgnored() throws Exception {
    Email draft = draft(newId(), "mine");
    draft.setDraftRevision(42L);
    draft.getContent()
         .setAttachments(List.of(new EmailAttachment(null, 4242L, "2", "forged.pdf", "application/pdf", null, MailFolder.DRAFTS,
                                                     1L, 1L, null)));

    KeptDraft kept = emailBoxService.keepAsNewDraft(draft, null, null, USER, false);

    assertEquals(List.of(), names(kept.getDraft()));
    assertEquals(1L, kept.getDraft().getDraftRevision());
  }

  /**
   * The size a mail may carry is counted on the bytes, whatever the client or the row
   * says: 25 MB fit, one byte more does not, and a smaller file after it still does.
   */
  @Test
  void theFilesOverTheSizeAMailMayCarryAreNamed() throws Exception {
    int max = EmailBoxService.MAX_OUTGOING_ATTACHMENTS_MB * 1024 * 1024;
    String full = upload("full.zip", max);
    String almost = upload("almost.zip", max - 1);
    String tooMuch = upload("two.txt", 2);
    String fits = upload("one.txt", 1);

    KeptDraft exact = keep(newId(), "mine", null, List.of(uploaded(full, "full.zip")));
    KeptDraft over = keep(newId(),
                          "mine",
                          null,
                          List.of(uploaded(almost, "almost.zip"), uploaded(tooMuch, "two.txt"), uploaded(fits, "one.txt")));

    assertEquals(List.of(), exact.getNotKept());
    assertEquals(List.of("two.txt"), over.getNotKept());
    assertEquals(List.of("almost.zip", "one.txt"), names(over.getDraft()));
  }

  /**
   * Asked again after an answer was lost, there is one draft, with the same files and the
   * same names missing.
   */
  @Test
  void askedTwiceItIsKeptOnce() throws Exception {
    long report = attach(USER, SOURCE, "report.pdf", "report");
    String upload = upload("new.txt", 3);
    String id = newId();
    List<KeptDraftFile> asked = List.of(file(report),
                                        uploaded(upload, "new.txt"),
                                        new KeptDraftFile(888_888L, null, "gone.pdf", null));
    KeptDraft first = keep(id, "mine", SOURCE, asked);

    KeptDraft second = keep(id, "mine", SOURCE, asked);

    assertEquals(List.of("gone.pdf"), first.getNotKept());
    assertEquals(List.of("gone.pdf"), second.getNotKept());
    assertEquals(Map.of(String.valueOf(report), copy(second.getDraft(), "report.pdf").getId(), upload, copy(second.getDraft(), "new.txt").getId()),
                 second.getCopies());
    assertEquals(first.getCopies(), second.getCopies());
    assertEquals(List.of("new.txt", "report.pdf"), names(second.getDraft()));
    assertEquals(copy(first.getDraft(), "new.txt").getFileId(), copy(second.getDraft(), "new.txt").getFileId());
    assertEquals(2, emailBoxDao.count());
  }

  /**
   * An upload is not released by the request: a text changed after its answer was lost is
   * kept under another id with the same file.
   */
  @Test
  void anUploadCanBeAskedForAgainUnderAnotherId() throws Exception {
    String upload = upload("new.txt", 3);
    keep(newId(), "one", null, List.of(uploaded(upload, "new.txt")));

    KeptDraft kept = keep(newId(), "two", null, List.of(uploaded(upload, "new.txt")));

    assertEquals(List.of("new.txt"), names(kept.getDraft()));
    verify(uploadService, never()).removeUploadResource(anyString());
  }

  /**
   * Asked again when the draft it comes from is gone, the pictures that were copied are
   * answered in their order. When one was not, which one is not known: they are named.
   */
  @Test
  void askedAgainOnceTheSourceIsGoneOnlyWhatIsMissingIsNamed() throws Exception {
    long photo = emailBoxStorage.copyDraftAttachment(USER, sourceDraft(), "photo.png", "image/png", "photo".getBytes()).getId();
    long scan = emailBoxStorage.copyDraftAttachment(USER, SOURCE, "image", "image/png", "scan".getBytes()).getId();
    String both = picture(SOURCE, photo) + picture(SOURCE, scan);
    String whole = newId();
    String partial = newId();
    String missing = picture(SOURCE, photo) + picture(SOURCE, 999_999L);
    KeptDraft first = keep(whole, both, SOURCE, null);
    keep(partial, missing, SOURCE, null);
    emailBoxStorage.deleteEmailsByIds(List.of(emailBoxStorage.getDraftByLocalId(USER, SOURCE).getId()));

    KeptDraft again = keep(whole, both, SOURCE, null);
    assertEquals(List.of(), again.getNotKept());
    assertEquals(2, again.getCopies().size());
    assertEquals(first.getCopies(), again.getCopies());
    KeptDraft unsure = keep(partial, missing, SOURCE, null);
    assertEquals(List.of("image", "image"), unsure.getNotKept());
    assertEquals(Map.of(), unsure.getCopies());
  }

  /**
   * A file named twice, by its chip and by the text, is copied once, in the file store too.
   */
  @Test
  void aFileNamedTwiceIsCopiedOnce() throws Exception {
    long photo = attach(USER, SOURCE, "photo.png", "photo");
    int before = files.size();

    KeptDraft kept = keep(newId(), picture(SOURCE, photo) + picture(SOURCE, photo), SOURCE, List.of(file(photo), file(photo)));

    assertEquals(List.of("photo.png"), names(kept.getDraft()));
    assertEquals(before + 1, files.size());
  }

  /**
   * A local id that is not a UUID is refused, and so is a user who may not use their
   * mailbox: nothing is stored.
   */
  @Test
  void aBadLocalIdOrAMailboxNotAllowedIsRefused() {
    for (String id : new String[] { null, "", "draft-1", newId() + "/x" }) {
      IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> keep(id, "mine", null, null));
      assertEquals("emailConnector.drafts.keep.invalidLocalId", refused.getMessage());
    }
    when(userEmailSettingService.canConnect(anyLong(), eq(USER))).thenReturn(false);
    assertThrows(IllegalAccessException.class, () -> keep(newId(), "mine", null, null));
    assertEquals(0, emailBoxDao.count());
  }

  /**
   * The copy in the mail server's Drafts folder is asked for once the draft is stored; a
   * server that does not answer leaves it kept here.
   */
  @Test
  void aPushThatFailsLeavesTheDraftKept() throws Exception {
    when(emailConnectorService.isServerDraftsEnabled()).thenReturn(true);
    String id = newId();
    when(userEmailSettingService.connect(anyString(), anyString())).thenAnswer(invocation -> {
      assertFalse(emailBoxDao.findAll().isEmpty(), "stored before the mail server is asked");
      throw new IllegalStateException("no answer");
    });

    KeptDraft kept = emailBoxService.keepAsNewDraft(draft(id, "mine"), null, null, USER, true);

    verify(userEmailSettingService).connect("1", USER);
    assertEquals(DraftState.LOCAL_ONLY, kept.getDraft().getDraftState());
    assertEquals("mine", emailBoxStorage.getDraftByLocalId(USER, id).getContent().getBody());
  }

  /**
   * A file still only in the source draft's copy on the mail server is asked of it first;
   * when the server does not answer it is named, and the text kept.
   */
  @Test
  void aFileStillOnTheMailServerIsFetchedOrNamed() throws Exception {
    Email imported = stored(USER, SOURCE);
    imported.setMailRemoteId(4242L);
    imported.getContent()
            .setAttachments(List.of(new EmailAttachment(null, 4242L, "2", "phone.pdf", "application/pdf", null, MailFolder.DRAFTS,
                                                        null, null, null)));
    emailBoxStorage.saveDraft(imported);
    long part = emailBoxStorage.getDraftAttachments(USER, SOURCE).get(0).getId();
    doThrow(new IllegalStateException("no answer")).when(userEmailSettingService).connect(anyString(), anyString());

    KeptDraft unrelated = keep(newId(), "mine", SOURCE, List.of());
    verify(userEmailSettingService, never()).connect(anyString(), anyString());
    KeptDraft kept = keep(newId(), "mine", SOURCE, List.of(file(part)));

    verify(userEmailSettingService).connect("1", USER);
    assertEquals(List.of(), unrelated.getNotKept());
    assertEquals(List.of("phone.pdf"), kept.getNotKept());
  }

  private KeptDraft keep(String id, String body, String source, List<KeptDraftFile> asked) throws IllegalAccessException {
    return emailBoxService.keepAsNewDraft(draft(id, body), source, asked, USER, false);
  }

  private static String newId() {
    return UUID.randomUUID().toString();
  }

  private static KeptDraftFile file(long id) {
    return new KeptDraftFile(id, null, "shown", "text/plain");
  }

  private static KeptDraftFile uploaded(String uploadId, String name) {
    return new KeptDraftFile(null, uploadId, name, "text/plain");
  }

  private static String picture(String draftLocalId, long id) {
    return "<img alt=\"x\" src=\"/email-connector/rest/email-box/drafts/" + draftLocalId + "/attachments/" + id + "\" width=\"10\">";
  }

  private static EmailAttachment copy(Email draft, String name) {
    return draft.getContent().getAttachments().stream().filter(row -> name.equals(row.getName())).findFirst().orElseThrow();
  }

  private static List<String> names(Email draft) {
    List<EmailAttachment> rows = draft.getContent().getAttachments();
    return rows == null ? List.of() : rows.stream().map(EmailAttachment::getName).sorted().toList();
  }

  private static Email draft(String id, String body) {
    Email draft = new Email();
    draft.setDraftLocalId(id);
    draft.setSubject("subject");
    draft.setContent(new EmailContent(body));
    return draft;
  }

  private static Email stored(String user, String id) {
    Email draft = draft(id, "theirs");
    draft.setUserId(user);
    draft.setFolder(MailFolder.DRAFTS);
    draft.setMailHeaderId("<" + id + "@example.org>");
    draft.setReceivedDate(new Date());
    draft.setDraftState(DraftState.LOCAL_ONLY);
    draft.setDraftRevision(1L);
    return draft;
  }

  private String sourceDraft() {
    emailBoxStorage.saveDraft(stored(USER, SOURCE));
    return SOURCE;
  }

  private long attach(String user, String id, String name, String content) {
    if (emailBoxStorage.getDraftByLocalId(user, id) == null) {
      emailBoxStorage.saveDraft(stored(user, id));
    }
    return emailBoxStorage.copyDraftAttachment(user, id, name, "application/pdf", content.getBytes()).getId();
  }

  private String upload(String name, int size) throws Exception {
    Path path = Files.write(uploads.resolve(name), new byte[size]);
    UploadResource resource = new UploadResource("upload-" + name, name);
    resource.setStoreLocation(path.toString());
    when(uploadService.getUploadResource(resource.getUploadId())).thenReturn(resource);
    return resource.getUploadId();
  }
}
