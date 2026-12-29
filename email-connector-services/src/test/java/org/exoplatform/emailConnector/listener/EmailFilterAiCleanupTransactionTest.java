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
package org.exoplatform.emailConnector.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.stereotype.Component;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.emailConnector.dao.EmailSyncStateDAO;
import org.exoplatform.emailConnector.entity.EmailSyncStateEntity;
import org.exoplatform.emailConnector.model.EmailConnector;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.plugin.EmailFilterProposalProvider;
import org.exoplatform.emailConnector.provider.EmailCredentialsResolver;
import org.exoplatform.emailConnector.service.EmailConnectorService;
import org.exoplatform.emailConnector.service.EmailContactCardDavSyncService;
import org.exoplatform.emailConnector.service.EmailFilterService;
import org.exoplatform.emailConnector.service.EmailManagedModeService;
import org.exoplatform.emailConnector.service.EmailSignatureService;
import org.exoplatform.emailConnector.service.UserEmailSettingService;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;

import io.meeds.social.translation.service.TranslationService;
import jakarta.mail.Authenticator;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;

/**
 * The approvals of the AI mail filters end when a disconnection, or a connection to
 * another account, ends: with a real database and a real transaction manager, the real
 * publisher and listeners, and a provider writing through its own transactional bean.
 * An approval is stood in for by a row of the user, which the provider deletes.
 */
@DataJpaTest(showSql = false)
@EnableAutoConfiguration
@TestPropertySource(properties = { "spring.liquibase.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop" })
@Import({ UserEmailSettingService.class, EmailFilterAiCleanupListener.class, ContactBookReleaseListener.class,
    EmailFilterAiCleanupTransactionTest.Approvals.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class EmailFilterAiCleanupTransactionTest {

  private static final String            USER     = "alice";

  private static final String            ADDRESS  = "alice@acme.com";

  private final Map<String, SettingValue<?>> settings = new HashMap<>();

  @Autowired
  private UserEmailSettingService        userEmailSettingService;

  @Autowired
  private EmailSyncStateDAO              emailSyncStateDAO;

  @Autowired
  private Approvals                      approvals;

  @Autowired
  private PlatformTransactionManager     transactionManager;

  @MockitoBean
  private EmailFilterService             emailFilterService;

  @MockitoBean
  private EmailContactCardDavSyncService emailContactCardDavSyncService;

  @MockitoBean
  private EmailSignatureService          emailSignatureService;

  @MockitoBean
  private SettingService                 settingService;

  @MockitoBean
  private CodecInitializer               codecInitializer;

  @MockitoBean
  private TranslationService             translationService;

  @MockitoBean
  private ExoFeatureService              featureService;

  @MockitoBean
  private EmailConnectorService          emailConnectorService;

  @MockitoBean
  private EmailManagedModeService        emailManagedModeService;

  @MockitoBean
  private OrganizationService            organizationService;

  @MockitoBean
  private EmailCredentialsResolver       emailCredentialsResolver;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setup() throws Exception {
    EmailFilterProposalProvider provider = mock(EmailFilterProposalProvider.class);
    doAnswer(invocation -> {
      approvals.end(invocation.getArgument(0));
      return null;
    }).when(provider).onMailboxDisconnected(anyString());
    ObjectProvider<EmailFilterProposalProvider> providers = mock(ObjectProvider.class);
    when(providers.orderedStream()).thenAnswer(invocation -> Stream.of(provider));
    // The service's own call to the provider runs, with the provider of the test.
    ReflectionTestUtils.setField(emailFilterService, "proposalProviders", providers);
    doCallRealMethod().when(emailFilterService).onMailboxDisconnected(anyString());
    keepSettings();
    EmailConnector connector = new EmailConnector();
    connector.setId(1L);
    connector.setImapUrl("imap.acme.com");
    connector.setImapPort("993");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(connector);
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    approvals.give(USER);
    assertTrue(approvalStands());
  }

  @AfterEach
  void cleanup() {
    emailSyncStateDAO.deleteAll();
  }

  @Test
  void aCommittedDisconnectionEndsTheApprovals() {
    userEmailSettingService.deleteUserEmailSetting(USER);

    assertFalse(approvalStands());
  }

  @Test
  void aRolledBackDisconnectionEndsTheApprovals() {
    // Another handler of the event fails as the transaction commits: it rolls back.
    doThrow(new IllegalStateException("contacts")).when(emailContactCardDavSyncService).releaseUnboundBooks(USER);

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.deleteUserEmailSetting(USER));

    assertFalse(approvalStands());
  }

  @Test
  void aFailedSignatureRemovalEndsTheApprovals() {
    doThrow(new IllegalStateException("signature")).when(emailSignatureService).deleteEmailSignature(USER);

    IllegalStateException failure = assertThrows(IllegalStateException.class,
                                                 () -> userEmailSettingService.deleteUserEmailSetting(USER));

    assertEquals("signature", failure.getMessage());
    assertFalse(approvalStands());
  }

  @Test
  void aFailedManagedModeMarkerRemovalEndsTheApprovals() {
    failTheRemovalOf(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY);

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.deleteUserEmailSetting(USER));

    assertFalse(approvalStands());
  }

  @Test
  void theApprovalsEndOnlyOnceTheSettingIsRemoved() {
    failTheRemovalOf(UserEmailSettingService.USER_EMAIL_SETTING_KEY);

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.deleteUserEmailSetting(USER));

    assertTrue(approvalStands());
  }

  @Test
  void aConnectionToAnotherAccountEndsTheApprovals() {
    // As the connection paths save the setting: inside their transaction.
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> userEmailSettingService
                                                                                                     .setUserEmailSetting(new UserEmailSetting(),
                                                                                                                          USER,
                                                                                                                          true));

    assertFalse(approvalStands());
  }

  @Test
  void withoutATransactionTheApprovalsEndBeforeAnotherHandlerFails() {
    doThrow(new IllegalStateException("contacts")).when(emailContactCardDavSyncService).releaseUnboundBooks(USER);

    assertThrows(IllegalStateException.class,
                 () -> userEmailSettingService.setUserEmailSetting(new UserEmailSetting(), USER, true));

    assertFalse(approvalStands());
  }

  @Test
  void aConnectionWithNoMailboxStoredEndsTheApprovals() throws Exception {
    connect(false, mock(Store.class));

    assertFalse(approvalStands());
  }

  @Test
  void aConnectionOfAnotherAddressEndsTheApprovals() throws Exception {
    stored("1", "bob@acme.com");

    connect(false, mock(Store.class));

    assertFalse(approvalStands());
  }

  @Test
  void aConnectionOnAnotherConnectorEndsTheApprovals() throws Exception {
    // A user leaves a connector for another one directly once it is inactive.
    EmailConnector inactive = new EmailConnector();
    inactive.setId(2L);
    inactive.setActive(false);
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(inactive);
    stored("2", ADDRESS);

    connect(false, mock(Store.class));

    assertFalse(approvalStands());
  }

  @Test
  void theSameAccountConnectedAgainKeepsTheApprovals() throws Exception {
    stored("1", "Alice@ACME.com");

    connect(false, mock(Store.class));

    assertTrue(approvalStands());
  }

  @Test
  void aConnectionOfAnAddressWithAnotherNonAsciiLetterEndsTheApprovals() throws Exception {
    // U+212A, the Kelvin sign, is another character than the letter k.
    stored("1", "\u212Aim@acme.com");

    connect("kim@acme.com", false, mock(Store.class));

    assertFalse(approvalStands());
  }

  @Test
  void aRefusedConnectionKeepsTheApprovals() throws Exception {
    Store store = mock(Store.class);
    doThrow(new MessagingException("refused")).when(store).connect();

    assertThrows(IllegalStateException.class, () -> connect(false, store));

    assertTrue(approvalStands());
  }

  @Test
  void aConnectionThatIsNotWrittenKeepsTheApprovals() {
    doThrow(new IllegalStateException("write")).when(settingService)
                                               .set(any(Context.class),
                                                    any(Scope.class),
                                                    eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                                                    any(SettingValue.class));

    assertThrows(IllegalStateException.class, () -> connect(false, mock(Store.class)));

    assertTrue(approvalStands());
  }

  @Test
  void aConnectionRolledBackAfterItsWriteEndsTheApprovals() {
    failTheRemovalOf(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY);

    assertThrows(IllegalStateException.class, () -> connect(false, mock(Store.class)));

    assertFalse(approvalStands());
  }

  @Test
  void aConnectionWithoutTheCleanupLeavesTheMailboxDataAlone() throws Exception {
    stored("1", "bob@acme.com");

    connect(false, mock(Store.class));

    assertFalse(approvalStands());
    // A handler of EmailBoxCleanupEvent, which also empties the mail cache.
    verify(emailContactCardDavSyncService, never()).releaseUnboundBooks(USER);
  }

  @Test
  void aConnectionWithTheCleanupTellsTheAiSideOnce() throws Exception {
    stored("1", "bob@acme.com");

    connect(true, mock(Store.class));

    verify(emailContactCardDavSyncService).releaseUnboundBooks(USER);
    verify(emailFilterService).onMailboxDisconnected(USER);
    assertFalse(approvalStands());
  }

  private void connect(boolean broadcast, Store store) throws Exception {
    connect(ADDRESS, broadcast, store);
  }

  private void connect(String address, boolean broadcast, Store store) throws Exception {
    UserEmailSetting setting = new UserEmailSetting();
    setting.setEmailConnectorId("1");
    setting.setEmailAddress(address);
    setting.setEmailPassword("secret");
    Session session = mock(Session.class);
    when(session.getStore()).thenReturn(store);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      userEmailSettingService.connectUserEmailSetting(setting, USER, broadcast);
    }
  }

  private void stored(String connectorId, String address) {
    settings.put(UserEmailSettingService.USER_EMAIL_SETTING_KEY,
                 SettingValue.create("{\"emailConnectorId\":\"" + connectorId + "\",\"emailAddress\":\"" + address + "\"}"));
  }

  // The settings read back what was written, as the settings service does.
  private void keepSettings() {
    doAnswer(invocation -> {
      settings.put(invocation.getArgument(2), invocation.getArgument(3));
      return null;
    }).when(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
    when(settingService.get(any(Context.class), any(Scope.class), anyString()))
                                                                              .thenAnswer(invocation -> settings.get(invocation.getArgument(2)));
    doAnswer(invocation -> {
      settings.remove(invocation.getArgument(2));
      return null;
    }).when(settingService).remove(any(Context.class), any(Scope.class), anyString());
  }

  private void failTheRemovalOf(String key) {
    doThrow(new IllegalStateException(key)).when(settingService)
                                           .remove(any(Context.class), any(Scope.class), eq(key));
  }

  private boolean approvalStands() {
    return emailSyncStateDAO.existsById(USER);
  }

  /**
   * The AI side's store: its writes go through a transactional method of its own, as a
   * repository's do.
   */
  @Component
  static class Approvals {

    @Autowired
    private EmailSyncStateDAO emailSyncStateDAO;

    @Transactional
    public void give(String username) {
      EmailSyncStateEntity entity = new EmailSyncStateEntity();
      entity.setUserId(username);
      entity.setCreatedDate(new Date());
      entity.setLastActivityDate(new Date());
      emailSyncStateDAO.save(entity);
    }

    @Transactional
    public void end(String username) {
      emailSyncStateDAO.deleteById(username);
    }
  }

  @Configuration
  @EntityScan(basePackageClasses = EmailSyncStateEntity.class)
  @EnableJpaRepositories(basePackageClasses = EmailSyncStateDAO.class)
  static class JpaSliceConfiguration {
  }
}
