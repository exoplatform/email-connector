/**
 * Copyright (C) 2025 eXo Platform SAS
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

import static org.mockito.Mockito.times;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.UndeclaredThrowableException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import javax.crypto.BadPaddingException;
import jakarta.mail.Authenticator;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.emailConnector.entity.UserEmailSettingEntity;
import org.exoplatform.emailConnector.event.ContactBookReleaseEvent;
import org.exoplatform.emailConnector.event.EmailBoxCleanupEvent;
import org.exoplatform.emailConnector.exception.ManagedConnectionLockedException;
import org.exoplatform.emailConnector.event.EmailBoxSyncEvent;
import org.exoplatform.emailConnector.event.EmailNotificationPreferencesChangedEvent;
import org.exoplatform.emailConnector.model.ContactPublishQueue;
import org.exoplatform.emailConnector.model.ContactPublishQueueEntry;
import org.exoplatform.emailConnector.model.EmailConnector;
import org.exoplatform.emailConnector.model.ContactSyncState;
import org.exoplatform.emailConnector.model.SyncStatus;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.TokenServiceInitializationException;
import org.exoplatform.emailConnector.provider.EmailCredentialsResolver;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsChannel;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsException;
import org.exoplatform.services.connector.credentials.ConnectorTargetRefusedException;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.UserHandler;
import org.exoplatform.services.organization.UserStatus;
import org.exoplatform.services.organization.impl.UserImpl;
import org.exoplatform.emailConnector.exception.CredentialsProviderMissingException;

import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.util.JsonUtils;
import lombok.SneakyThrows;

@SpringBootTest(classes = { UserEmailSettingService.class })
@ExtendWith(MockitoExtension.class)
public class UserEmailSettingServiceTest {

  private static final String       TEST_USER = "testuser";

  /** Where the stored states are: renaming it orphans every one of them. */
  private static final Scope        CONTACT_SYNC_STATE_SCOPE  = Scope.APPLICATION.id("EMAIL_CONTACT_SYNC_STATE");

  @MockitoBean
  private SettingService            settingService;

  @MockitoBean
  private CodecInitializer          codecInitializer;

  @MockitoBean
  private TranslationService        translationService;

  @MockitoBean
  private ExoFeatureService         featureService;

  @MockitoBean
  private EmailConnectorService     emailConnectorService;

  @MockitoBean
  private ApplicationEventPublisher eventPublisher;

  @MockitoBean
  private EmailSignatureService     emailSignatureService;

  @MockitoBean
  private EmailCredentialsResolver  emailCredentialsResolver;

  @MockitoBean
  private EmailManagedModeService   emailManagedModeService;

  @MockitoBean
  private OrganizationService       organizationService;

  @MockitoBean
  private UserHandler               userHandler;

  @Autowired
  private UserEmailSettingService   userEmailSettingService;

  /**
   * Managed mode governs nobody unless a test says so. Stated, because a mocked
   * {@code Long} answers 0, not null: left alone, every user would be governed by
   * connector 0.
   */
  @BeforeEach
  @SneakyThrows
  void managedModeGovernsNobodyByDefault() {
    when(emailManagedModeService.checkUserMayChangeConnection(anyString(), any())).thenReturn(null);
    when(emailManagedModeService.designatedConnectorFor(anyString())).thenReturn(null);
  }

  @BeforeEach
  void everyUserExists() throws Exception {
    lenient().when(organizationService.getUserHandler()).thenReturn(userHandler);
    lenient().when(userHandler.findUserByName(anyString(), eq(UserStatus.ANY))).thenAnswer(invocation -> new UserImpl(invocation.getArgument(0)));
  }

  @Test
  @SneakyThrows
  void connectUserEmailSetting() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(false);
    UserEmailSetting userEmailSetting = userEmailSetting();
    assertThrows(IllegalAccessException.class,
                 () -> userEmailSettingService.connectUserEmailSetting(userEmailSetting, TEST_USER, false));
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    EmailConnector emailConnector = emailConnector();
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector);
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      when(store.isConnected()).thenReturn(true);
      when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
      userEmailSettingService.connectUserEmailSetting(userEmailSetting, TEST_USER, false);
      // Validating a typed password asks NO provider: the setting is not stored yet, so a
      // provider would be answering about the previous one, or about nothing at all.
      verifyNoInteractions(emailCredentialsResolver);
      verify(store).connect();
      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
    }
  }

  @Test
  @SneakyThrows
  void setUserEmailSetting() {
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    UserEmailSetting userEmailSetting = userEmailSetting();
    userEmailSettingService.setUserEmailSetting(userEmailSetting, TEST_USER, false);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * Pins the fix for the per-user sync period injection: nothing in the platform
   * rejects a client-supplied {@code emailBoxUserSyncPeriod}, and
   * the period resolver of the time preferred a stored per-user value over the
   * administration-wide one — so a crafted
   * {@code PUT /user-email-setting} could otherwise schedule a 1-minute sync for
   * that user, undercutting whatever floor an administrator set. The field must
   * never survive into what gets persisted, whatever the caller sent.
   */
  @Test
  @SneakyThrows
  void aClientSuppliedSyncPeriodIsNeverPersisted() {
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    UserEmailSetting userEmailSetting = userEmailSetting();
    userEmailSetting.setEmailBoxUserSyncPeriod(1);

    userEmailSettingService.setUserEmailSetting(userEmailSetting, TEST_USER, false);

    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), stored.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(stored.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertNull(persisted.getEmailBoxUserSyncPeriod(),
               "a client-supplied sync period must never reach persistence — it would undercut the admin-set floor");
  }

  /**
   * A settings write handed back a model whose read could not decode the password
   * keeps the stored ciphertext. Every read-modify-write writer hands back the model
   * getUserEmailSetting built, whose password is null whenever the decode failed -- a
   * codec the instance cannot initialise, a ciphertext written under another key --
   * and writing that null would turn a transient or repairable failure into a deleted
   * credential.
   */
  @Test
  @SneakyThrows
  void aWriteWithoutAPasswordKeepsTheStoredCiphertext() {
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"emailPassword\":\"storedCipher\"}");
    UserEmailSetting model = userEmailSetting();
    model.setEmailPassword(null);
    model.setPasswordUnreadable(true);

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertEquals("storedCipher", persisted.getEmailPassword());
  }

  /**
   * A model built by a caller with no password -- a deliberate passwordless
   * connection, not a read whose decode failed -- clears the stored password: the
   * intent is carried by the read's mark, never inferred from a null field.
   */
  @Test
  @SneakyThrows
  void aDeliberatePasswordlessWriteClearsTheStoredCiphertext() {
    UserEmailSetting model = userEmailSetting();
    model.setEmailPassword(null);

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertNull(persisted.getEmailPassword());
    verify(settingService, never()).get(any(Context.class), any(Scope.class), anyString());
  }

  /**
   * The stored ciphertext is kept for the same account only: a marked model naming
   * another connector or address than the stored document does not carry that
   * document's password over.
   */
  @Test
  @SneakyThrows
  void anotherAccountsCiphertextIsNeverCarriedOver() {
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"other@host\",\"emailPassword\":\"storedCipher\"}");
    UserEmailSetting model = userEmailSetting();
    model.setEmailPassword(null);
    model.setPasswordUnreadable(true);

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertNull(persisted.getEmailPassword());
  }

  /**
   * The guard above must not get in the way of the one write that carries a
   * password: a new password replaces the stored one, and the stored one is not
   * even read.
   */
  @Test
  @SneakyThrows
  void aWriteWithAPasswordReplacesTheStoredOne() {
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codec.encode("newSecret")).thenReturn("newCipher");
    when(codecInitializer.getCodec()).thenReturn(codec);
    UserEmailSetting model = userEmailSetting();
    model.setEmailPassword("newSecret");

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertEquals("newCipher", persisted.getEmailPassword());
    verify(settingService, never()).get(any(Context.class), any(Scope.class), anyString());
  }

  @Test
  void getUserEmailSetting() throws TokenServiceInitializationException {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    String userEmailSettingJsonObject =
                                      "{\"emailConnectorId\":\"1\",\"emailConnectorImageUrl\":null,\"emailConnectorIcon\":null,\"emailAddress\":\"testEmail\",\"emailPassword\":\"testPassword\"}";
    when(userEmailSettingValue.getValue()).thenReturn(userEmailSettingJsonObject);
    EmailConnector emailConnector = emailConnector();
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector);
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    userEmailSettingService.getUserEmailSetting(TEST_USER);
    verify(settingService).get(any(Context.class), any(Scope.class), anyString());
    verify(emailConnectorService).getEmailConnector(1L);
  }

  /**
   * EXO-89997. The read the Personal credentials source runs on every connection
   * and every send is the settings read alone: the connector decoration is a
   * database read that credentials never need.
   */
  @Test
  @SneakyThrows
  void theStoredSettingIsReadWithoutTheConnector() {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"emailPassword\":\"cipher\"}");
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codecInitializer.getCodec()).thenReturn(codec);
    when(codec.decode("cipher")).thenReturn("clear");

    UserEmailSetting stored = userEmailSettingService.getStoredUserEmailSetting(TEST_USER);

    assertEquals("1", stored.getEmailConnectorId());
    assertEquals("testEmail", stored.getEmailAddress());
    assertEquals("clear", stored.getEmailPassword());
    verifyNoInteractions(emailConnectorService);
  }

  /**
   * The stored address is read for mapping a server's identifiers to people: no
   * connector, and the credentials next to it never decoded.
   */
  @Test
  void theStoredAddressIsReadWithoutTheCredentials() {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\" Test@Email \",\"emailPassword\":\"cipher\"}");

    assertEquals("Test@Email", userEmailSettingService.getStoredEmailAddress(TEST_USER));

    verifyNoInteractions(codecInitializer, emailConnectorService);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(null);
    assertNull(userEmailSettingService.getStoredEmailAddress(TEST_USER));
  }

  /** EXO-90610. The stored read says whether there is a readable password to keep. */
  @Test
  @SneakyThrows
  void theStoredReadSaysWhetherAPasswordIsKept() {
    stubStoredSetting("1", "testEmail", "cipher", "clear");

    assertTrue(userEmailSettingService.getStoredUserEmailSetting(TEST_USER).isPasswordStored());
  }

  /**
   * EXO-90610. The settings read never carries the password, so re-saving the same
   * account posts a blank one, which means unchanged: the stored password is what the
   * mailbox is opened with and what is saved again.
   */
  @Test
  @SneakyThrows
  void aBlankPasswordOnTheSameAccountKeepsTheStoredOne() {
    AbstractCodec codec = stubStoredSetting("1", "testEmail", "cipher", "clear");
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword("");
    posted.setEmailAddress("TestEmail");
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);

      userEmailSettingService.connectUserEmailSetting(posted, TEST_USER, false);

      verify(store).connect();
      verify(codec).encode("clear");
      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
    }
  }

  /**
   * EXO-90610. The stored password belongs to one mailbox: a blank password for
   * another address is refused, before any mailbox is tried and before anything is
   * saved.
   */
  @Test
  @SneakyThrows
  void aBlankPasswordForAnotherAddressIsRefused() {
    stubStoredSetting("1", "testEmail", "cipher", "clear");
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword(null);
    posted.setEmailAddress("other@example.invalid");

    assertRefusedWithoutTryingAnyMailbox(posted);
  }

  /**
   * EXO-90610. Same rule for another connector. canConnect lets it through when the
   * stored connector was deactivated, and the stored password must then never reach
   * the other connector's server.
   */
  @Test
  @SneakyThrows
  void aBlankPasswordForAnotherConnectorIsRefused() {
    stubStoredSetting("1", "testEmail", "cipher", "clear");
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    EmailConnector deactivated = emailConnector();
    deactivated.setActive(false);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(deactivated);
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword("");
    posted.setEmailConnectorId("2");

    assertRefusedWithoutTryingAnyMailbox(posted);
  }

  private void assertRefusedWithoutTryingAnyMailbox(UserEmailSetting posted) {
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                      () -> userEmailSettingService.connectUserEmailSetting(posted,
                                                                                                           TEST_USER,
                                                                                                           false));

      assertEquals(UserEmailSettingService.PASSWORD_REQUIRED, refused.getMessage());
      mockedSession.verifyNoInteractions();
    }
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * EXO-90610. A stored password the instance cannot decode is no password to keep:
   * a blank password on the same account is refused, and no mailbox is tried with a
   * missing one.
   */
  @Test
  @SneakyThrows
  void aBlankPasswordOnTheSameAccountWithNoReadablePasswordIsRefused() {
    AbstractCodec codec = stubStoredSetting("1", "testEmail", "cipherFromAnotherKey", null);
    when(codec.decode("cipherFromAnotherKey")).thenThrow(new UndeclaredThrowableException(new BadPaddingException("Given final block not properly padded")));
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword("");

    assertRefusedWithoutTryingAnyMailbox(posted);
  }

  /** EXO-90610. With nothing stored, a blank password is refused before any mailbox is tried. */
  @Test
  @SneakyThrows
  void aBlankPasswordWithNothingStoredIsRefused() {
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(null);
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword("");

    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                    () -> userEmailSettingService.connectUserEmailSetting(posted,
                                                                                                         TEST_USER,
                                                                                                         false));

    assertEquals(UserEmailSettingService.PASSWORD_REQUIRED, refused.getMessage());
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /** EXO-90610. A typed password is used as typed, whatever is stored. */
  @Test
  @SneakyThrows
  void aTypedPasswordReplacesTheStoredOne() {
    AbstractCodec codec = stubStoredSetting("1", "testEmail", "cipher", "clear");
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailPassword("typed");
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));

      userEmailSettingService.connectUserEmailSetting(posted, TEST_USER, false);

      verify(codec).encode("typed");
      verify(codec, never()).encode("clear");
    }
  }

  private AbstractCodec stubStoredSetting(String connectorId, String address, String cipher, String clear) throws Exception {
    SettingValue storedValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(storedValue);
    when(storedValue.getValue()).thenReturn("{\"emailConnectorId\":\"" + connectorId + "\",\"emailAddress\":\"" + address
        + "\",\"emailPassword\":\"" + cipher + "\"}");
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codecInitializer.getCodec()).thenReturn(codec);
    when(codec.decode(cipher)).thenReturn(clear);
    return codec;
  }

  /** EXO-89997. No stored document is no mailbox. */
  @Test
  void noStoredSettingIsNoStoredMailbox() {
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(null);

    UserEmailSetting stored = userEmailSettingService.getStoredUserEmailSetting(TEST_USER);

    assertNull(stored.getEmailConnectorId());
    assertNull(stored.getEmailPassword());
    verifyNoInteractions(emailConnectorService, codecInitializer);
  }

  /** EXO-89997. A stored document naming no connector is no mailbox. */
  @Test
  void aSettingNamingNoConnectorIsNoStoredMailbox() {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailAddress\":\"testEmail\"}");

    assertNull(userEmailSettingService.getStoredUserEmailSetting(TEST_USER).getEmailConnectorId());
    assertNull(userEmailSettingService.getStoredUserEmailSetting(TEST_USER).getEmailAddress());
    verifyNoInteractions(emailConnectorService);
  }

  /**
   * EXO-91325. A stored value that does not parse as a mail setting -- one the user
   * can write through the platform's generic settings REST -- is no mailbox, read
   * through the real parser: social's {@code JsonUtils} throws Jackson's checked
   * exception for the first four, sneakily, and reads a JSON {@code null} and a
   * blank value as null.
   */
  @ParameterizedTest
  @ValueSource(strings = { "not a mail setting", "[\"1\"]", "\"1\"", "{\"emailConnectorId\":", "null", " " })
  void aStoredValueThatIsNotAMailSettingIsNoStoredMailbox(String stored) {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn(stored);

    assertNull(userEmailSettingService.getStoredUserEmailSetting(TEST_USER).getEmailConnectorId());
    assertNull(userEmailSettingService.getUserEmailSetting(TEST_USER).getEmailConnectorId());
    verifyNoInteractions(emailConnectorService, codecInitializer);
  }

  /**
   * EXO-91325. A stored connector id that is not a number is no mailbox: the
   * readers that parse it with {@code Long.parseLong}, the connector decoration
   * first, would otherwise fail on it.
   */
  @Test
  void aStoredConnectorIdThatIsNotANumberIsNoStoredMailbox() {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"gmail\",\"emailAddress\":\"testEmail\"}");

    assertNull(userEmailSettingService.getStoredUserEmailSetting(TEST_USER).getEmailConnectorId());
    assertNull(userEmailSettingService.getUserEmailSetting(TEST_USER).getEmailConnectorId());
    verifyNoInteractions(emailConnectorService, codecInitializer);
  }

  @Test
  @SneakyThrows
  void aPasswordThatIsNotSetNeverReachesTheCodec() {
    // A password that is not set must not reach the codec: it answered a null and
    // the whole settings read failed. The codec is deliberately NOT stubbed here,
    // so a path that still reaches it fails on the null mock exactly as production
    // did.
    UserEmailSetting userEmailSetting = userEmailSetting();
    userEmailSetting.setEmailPassword(null);

    userEmailSettingService.setUserEmailSetting(userEmailSetting, TEST_USER, false);

    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * The sibling of the case above, one layer down: the password IS set, and the
   * codec cannot decrypt it because the instance no longer holds the key it was
   * written under. {@code JCASymmetricCodec} answers that with an
   * {@link UndeclaredThrowableException} wrapping a {@link BadPaddingException},
   * which used to escape the settings read and turn
   * {@code GET /user-email-setting} into a 500 -- taking with it the drawer, the
   * badge, the MCP tools and both sync services, all of which read through
   * {@code getUserEmailSetting}. Worse, the settings read is what serves the form
   * the user would reconnect from, so the UI offered no way out.
   *
   * The account must come back readable, with the unusable password reported as
   * absent.
   */
  @Test
  @SneakyThrows
  void aPasswordEncryptedUnderAnotherCodecKeyLeavesTheAccountReadable() {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\","
        + "\"emailPassword\":\"cipherFromAnotherKey\"}");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codec.decode("cipherFromAnotherKey")).thenThrow(new UndeclaredThrowableException(new BadPaddingException("Given final block not properly padded")));
    when(codecInitializer.getCodec()).thenReturn(codec);

    UserEmailSetting read = userEmailSettingService.getUserEmailSetting(TEST_USER);

    assertNotNull(read);
    assertEquals("testEmail", read.getEmailAddress());
    assertNull(read.getEmailPassword());
    assertTrue(read.isPasswordUnreadable(), "the read marks the model, so a write handed it back keeps the stored ciphertext");
    assertFalse(read.isPasswordStored(), "a password that cannot be decoded is not one the screen may offer to keep");
  }

  /**
   * A read that decodes its password -- or finds none stored -- marks nothing: only a
   * decode failure does.
   */
  @Test
  @SneakyThrows
  void aReadThatDecodesItsPasswordMarksNothing() {
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"emailPassword\":\"cipher\"}");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codec.decode("cipher")).thenReturn("clear");
    when(codecInitializer.getCodec()).thenReturn(codec);

    UserEmailSetting read = userEmailSettingService.getUserEmailSetting(TEST_USER);

    assertEquals("clear", read.getEmailPassword());
    assertFalse(read.isPasswordUnreadable());
  }

  /**
   * The automatic-push preference rides the settings document, and its writer
   * must not do anything ELSE. Turning the binding on or off releases the
   * contacts of the book being left; a preference about future saves has no
   * business setting that in motion, which is why it has its own method and
   * its own endpoint rather than a second field on the binding.
   */
  @Test
  @SneakyThrows
  void theAutoPublishPreferenceIsStoredWithoutReleasingAnything() {
    // The publisher mock is pinned in by hand: for ApplicationEventPublisher the
    // context registers ITSELF as a resolvable dependency and can win the
    // @Autowired resolution, which would make the "never published" assertion
    // below pass without ever having watched the real one.
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"carddavEnabled\":true}");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));

    userEmailSettingService.updateAddressBookAutoPublish(TEST_USER, true);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               written.capture());
    assertTrue(written.getValue().getValue().toString().contains("\"carddavAutoPublish\":true"));
    // The binding itself is untouched, so nothing lets go of any contacts.
    assertTrue(written.getValue().getValue().toString().contains("\"carddavEnabled\":true"));
    verify(eventPublisher, never()).publishEvent(any(ContactBookReleaseEvent.class));
  }

  /**
   * The badge counts by the notification preference, so saving it has to reach
   * the badge — through an event, since this service cannot call the mail
   * service without closing a bean cycle. The stored preference is "all"; the
   * user narrows it to two categories, and the badge is told.
   */
  @Test
  void savingTheNotificationPreferenceTellsTheBadge() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\"}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.FALSE, List.of(1L, 2L), null);

    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               any(SettingValue.class));
    verify(eventPublisher).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * The default-view toggle shares the same write and does not move the count. A
   * save that changed only that — the notification half exactly as stored — is
   * written, and announces nothing: an unchanged preference must not cost the
   * badge an eviction, a frame and a re-fetch.
   */
  @Test
  void savingOnlyTheDefaultViewLeavesTheBadgeAlone() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"notifyAllCategories\":false,\"notifyCategories\":[1,2]}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.FALSE, List.of(1L, 2L), 5L);

    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               any(SettingValue.class));
    verify(eventPublisher, never()).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * The same selection spelled differently — the ids in another order, as a client
   * that rebuilds its chips will post them — is not a change. An event here would
   * cost the badge an eviction for a preference that reads exactly as before.
   */
  @Test
  void savingTheSameSelectionInAnotherOrderLeavesTheBadgeAlone() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"notifyAllCategories\":false,\"notifyCategories\":[1,2]}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.FALSE, List.of(2L, 1L), null);

    verify(eventPublisher, never()).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * And the ids are irrelevant while the switch is on: a user notified for
   * everything who posts a different (unused) selection has changed nothing the
   * badge reads.
   */
  @Test
  void savingUnusedCategoryIdsUnderNotifyAllLeavesTheBadgeAlone() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"notifyAllCategories\":true,\"notifyCategories\":[1]}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.TRUE, List.of(1L, 2L, 3L), null);

    verify(eventPublisher, never()).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * A first save of "notify me for all" over a setting that never stored the switch
   * is not a change: the badge reads null and true as the same "all", and the
   * detector reads them the same way.
   */
  @Test
  void aFirstSaveOfNotifyAllLeavesTheBadgeAlone() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\"}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.TRUE, List.of(), null);

    verify(eventPublisher, never()).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * A null id inside the posted selection — reachable by any direct caller of the
   * endpoint, if not by the client — is ignored, not a failed save: the rule that
   * reads the selection has always tolerated one. The real change beside it still
   * tells the badge.
   */
  @Test
  void aNullIdInTheSelectionIsIgnoredNotRefused() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    storedSetting("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\",\"notifyAllCategories\":false,\"notifyCategories\":[1]}");

    userEmailSettingService.updateEmailPreferences(TEST_USER, Boolean.FALSE, Arrays.asList(2L, null), null);

    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               any(SettingValue.class));
    verify(eventPublisher).publishEvent(any(EmailNotificationPreferencesChangedEvent.class));
  }

  /**
   * A stored settings document for the test user, with the connector it names
   * resolving, so the read comes back as a connected mailbox.
   *
   * @param json the stored document
   */
  @SneakyThrows
  private void storedSetting(String json) {
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn(json);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
  }

  /**
   * With no connected mailbox there is no settings document to write into, and
   * inventing one would store a preference about an account that does not
   * exist.
   */
  @Test
  void theAutoPublishPreferenceIsNotStoredWithoutAMailbox() {
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(null);

    userEmailSettingService.updateAddressBookAutoPublish(TEST_USER, true);

    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                                        any(SettingValue.class));
  }

  @Test
  void theSyncStateLivesUnderItsOwnKeyInAGlobalContext() {
    // Not inside userEmailSetting: the mailbox sync rewrites that whole document on
    // every status update, so sharing the key would have the two syncs overwriting
    // each other's fields. Not in the user's own context either: the user can write
    // it through the generic settings REST, and the state names the address the
    // sync calls with the user's credentials.
    ContactSyncState state = new ContactSyncState();
    state.setCtag("ctag-1");
    state.setStatus(SyncStatus.SUCCESS);

    userEmailSettingService.setContactSyncState(state, TEST_USER);

    verify(settingService).set(eq(Context.GLOBAL),
                               eq(CONTACT_SYNC_STATE_SCOPE),
                               eq(TEST_USER),
                               any(SettingValue.class));
    verify(settingService, never()).set(eq(Context.USER.id(TEST_USER)), any(Scope.class), anyString(), any(SettingValue.class));
  }

  @Test
  void writingTheSyncStateDropsTheCopyEarlierVersionsKeptInTheUsersContextOnce() {
    // Its own user: the service outlives each test, and so does what it removed.
    String username = "legacy-writer";

    userEmailSettingService.setContactSyncState(new ContactSyncState(), username);
    userEmailSettingService.setContactSyncState(new ContactSyncState(), username);

    verify(settingService, times(1)).remove(Context.USER.id(username),
                                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                            UserEmailSettingService.CONTACT_SYNC_STATE_KEY);
  }

  @Test
  void resettingTheSyncStateDropsTheLegacyCopyEvenWhenAWriteAlreadyDid() {
    String username = "legacy-resetter";
    userEmailSettingService.setContactSyncState(new ContactSyncState(), username);

    userEmailSettingService.clearContactSyncState(username);

    verify(settingService, times(2)).remove(Context.USER.id(username),
                                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                            UserEmailSettingService.CONTACT_SYNC_STATE_KEY);
  }

  @Test
  void aSyncStateWrittenAfterItsUserWasDeletedIsRemovedAgain() throws Exception {
    // A run still going when its user was deleted writes after the deletion's
    // cleanup removed the entry; the platform removed the user first.
    when(userHandler.findUserByName("deleted-user", UserStatus.ANY)).thenReturn(null);

    userEmailSettingService.setContactSyncState(new ContactSyncState(), "deleted-user");

    // Checked after the write: a check before it would miss a deletion during it.
    InOrder inOrder = inOrder(settingService, userHandler);
    inOrder.verify(settingService).set(eq(Context.GLOBAL), eq(CONTACT_SYNC_STATE_SCOPE), eq("deleted-user"), any(SettingValue.class));
    inOrder.verify(userHandler).findUserByName("deleted-user", UserStatus.ANY);
    inOrder.verify(settingService).remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, "deleted-user");
  }

  @Test
  void theSyncStateOfAnExistingUserIsKept() {
    userEmailSettingService.setContactSyncState(new ContactSyncState(), TEST_USER);

    verify(settingService, never()).remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, TEST_USER);
  }

  @Test
  void theSyncStateIsKeptWhenItsUserCannotBeLookedUp() throws Exception {
    when(userHandler.findUserByName(TEST_USER, UserStatus.ANY)).thenThrow(new IllegalStateException("directory down"));

    userEmailSettingService.setContactSyncState(new ContactSyncState(), TEST_USER);

    verify(settingService, never()).remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, TEST_USER);
  }

  @Test
  void aSyncStateTheUserWroteInTheirOwnContextIsNeverRead() {
    // What a user can PUT through the generic settings REST: their own context, any
    // scope, any key. Were it read, the next sync would reuse this address book
    // and send the user's credentials to it.
    ContactSyncState forged = new ContactSyncState();
    forged.setAddressBookHref("https://attacker.example.net/collect/");
    forged.setConfiguredUrl("https://mail.example.com");
    forged.setCtag("ctag-forged");
    lenient().when(settingService.get(Context.USER.id(TEST_USER),
                                      UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                      UserEmailSettingService.CONTACT_SYNC_STATE_KEY))
             .thenAnswer(invocation -> SettingValue.create(JsonUtils.toJsonString(forged)));

    ContactSyncState state = userEmailSettingService.getContactSyncState(TEST_USER);

    assertNull(state.getAddressBookHref());
    assertNull(state.getConfiguredUrl());
    assertNull(state.getCtag());
  }

  @Test
  void theSyncStateIsReadBackFromTheGlobalContext() {
    ContactSyncState stored = new ContactSyncState();
    stored.setAddressBookHref("https://mail.example.com/dav/testuser/default/");
    stored.setConfiguredUrl("https://mail.example.com");
    stored.setCtag("ctag-1");
    when(settingService.get(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, TEST_USER))
        .thenAnswer(invocation -> SettingValue.create(JsonUtils.toJsonString(stored)));

    ContactSyncState state = userEmailSettingService.getContactSyncState(TEST_USER);

    assertEquals("https://mail.example.com/dav/testuser/default/", state.getAddressBookHref());
    assertEquals("https://mail.example.com", state.getConfiguredUrl());
    assertEquals("ctag-1", state.getCtag());
  }

  @Test
  void clearingTheSyncStateRemovesBothCopies() {
    userEmailSettingService.clearContactSyncState(TEST_USER);

    verify(settingService).remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, TEST_USER);
    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.CONTACT_SYNC_STATE_KEY);
  }

  @Test
  void anAbsentSyncStateReadsAsNeverHavingRun() {
    when(settingService.get(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, TEST_USER)).thenReturn(null);

    ContactSyncState state = userEmailSettingService.getContactSyncState(TEST_USER);

    assertNotNull(state);
    assertNull(state.getCtag());
  }

  @Test
  void thePublishQueueSurvivesItsTripThroughSettingsJson() {
    // The queue's whole persistence is one JSON string in settings; this pins
    // that a parked entry comes back exactly as it went in -- id, attempts,
    // parked flag AND the reason, which is the part "never silent" rides on.
    ContactPublishQueue queue = new ContactPublishQueue();
    queue.getEntries().add(new ContactPublishQueueEntry(42L, 1721000000000L, 2, true, "server said no", "boom", 1721000060000L));
    queue.getEntries().add(new ContactPublishQueueEntry(43L, 1721000001000L, 0, false, null, null, null));

    userEmailSettingService.setContactPublishQueue(queue, TEST_USER);

    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.CONTACT_PUBLISH_QUEUE_KEY),
                               stored.capture());
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.CONTACT_PUBLISH_QUEUE_KEY)))
                       .thenReturn((SettingValue) SettingValue.create(stored.getValue().getValue().toString()));

    ContactPublishQueue reread = userEmailSettingService.getContactPublishQueue(TEST_USER);

    assertEquals(2, reread.getEntries().size());
    ContactPublishQueueEntry parked = reread.getEntries().get(0);
    assertEquals(42L, parked.getContactId());
    assertEquals(2, parked.getAttempts());
    assertTrue(parked.isParked());
    assertEquals("server said no", parked.getParkedReason());
    assertEquals("boom", parked.getLastError());
    ContactPublishQueueEntry pending = reread.getEntries().get(1);
    assertEquals(43L, pending.getContactId());
    assertFalse(pending.isParked());
    assertNull(pending.getParkedReason());
  }

  @Test
  void anAbsentPublishQueueReadsAsEmptyNeverNull() {
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.CONTACT_PUBLISH_QUEUE_KEY)))
                       .thenReturn(null);

    ContactPublishQueue queue = userEmailSettingService.getContactPublishQueue(TEST_USER);

    assertNotNull(queue);
    assertNotNull(queue.getEntries());
    assertTrue(queue.getEntries().isEmpty());
  }

  @Test
  void anUnreadableStoredQueueReadsAsEmptyRatherThanFailing() {
    // Losing the stored document loses reminders, never contacts -- the
    // contacts are rows of the store. Failing the read would lose the drain too.
    SettingValue<?> broken = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.CONTACT_PUBLISH_QUEUE_KEY)))
                       .thenReturn((SettingValue) broken);
    when(broken.getValue()).thenReturn((Object) "this is not json");

    ContactPublishQueue queue = userEmailSettingService.getContactPublishQueue(TEST_USER);

    assertNotNull(queue);
    assertTrue(queue.getEntries().isEmpty());
  }

  @Test
  void deleteUserEmailSetting() {
    // The publisher mock is pinned in by hand, as the preference tests above do.
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    userEmailSettingService.deleteUserEmailSetting(TEST_USER);
    verify(settingService).remove(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY));
    // The managed-mode mark goes with the connection it marked.
    verify(settingService).remove(any(Context.class), any(Scope.class), eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY));
    // Disconnecting takes the signature along -- its own settings document and its
    // uploaded image file, which nothing else would ever clean up.
    verify(emailSignatureService).deleteEmailSignature(TEST_USER);
    // ... and the cached mail: a disconnection, a managed one included, ends in
    // EmailBoxCleanupEvent, whose listener deletes it.
    verify(eventPublisher).publishEvent(any(EmailBoxCleanupEvent.class));
  }

  @Test
  void getUserEmailSettingsByEmailConnectorId() throws TokenServiceInitializationException {
    Context context1 = mock(Context.class);
    when(context1.getId()).thenReturn("user1");
    Context context2 = mock(Context.class);
    when(context2.getId()).thenReturn("user2");
    List<Context> contexts = List.of(context1, context2);
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(),
                                                                anyString(),
                                                                anyString(),
                                                                anyString(),
                                                                anyInt(),
                                                                anyInt())).thenReturn(contexts);
    SettingValue userEmailSettingValue1 = mock(SettingValue.class);
    when(userEmailSettingValue1.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail1\",\"emailPassword\":\"testPassword1\"}");
    SettingValue userEmailSettingValue2 = mock(SettingValue.class);
    when(userEmailSettingValue2.getValue()).thenReturn("{\"emailConnectorId\":\"2\",\"emailAddress\":\"testEmail2\",\"emailPassword\":\"testPassword2\"}");
    when(settingService.get(Context.USER.id("user1"),
                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            UserEmailSettingService.USER_EMAIL_SETTING_KEY)).thenReturn(userEmailSettingValue1);
    when(settingService.get(Context.USER.id("user2"),
                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            UserEmailSettingService.USER_EMAIL_SETTING_KEY)).thenReturn(userEmailSettingValue2);
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    List<String> users = userEmailSettingService.getUserEmailSettingsByEmailConnectorId(1L);
    assertEquals(1, users.size());

  }

  @Test
  void connect() throws MessagingException, ConnectorCredentialsException {
    EmailConnector withProvider = emailConnector();
    withProvider.setAuthProviderName("personal");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(withProvider);
    Authenticator provided = new Authenticator() {
    };
    when(emailCredentialsResolver.authenticator(any(), any(), any(), any())).thenReturn(provided);
    Session session = mock(Session.class);
    ArgumentCaptor<Authenticator> onTheSession = ArgumentCaptor.forClass(Authenticator.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), onTheSession.capture())).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);

      userEmailSettingService.connect(userEmailSetting().getEmailConnectorId(), TEST_USER);

      // Asked on IMAP, for this connector row's own provider, and for the eXo login —
      // never for the stored address, which is the provider's business to derive.
      verify(emailCredentialsResolver).authenticator(null, "personal", TEST_USER, ConnectorCredentialsChannel.IMAP);
      assertSame(provided, onTheSession.getValue(), "the session must authenticate with what the provider produced");
      // The no-args form: the four-argument connect(host, port, user, password) is what
      // carried the stored password, and its absence is the migration.
      verify(store).connect();
      verify(store, never()).connect(anyString(), anyInt(), anyString(), anyString());
    }
  }

  /**
   * The guard the migration stands on: with no credentials contract wired, a mailbox
   * connection is refused rather than authenticated with the stored password behind
   * the administrator's back. Mutation-verified: with the null check removed the call
   * ends in a NullPointerException, not this refusal.
   */
  @Test
  void authenticatorForRefusesToRunWithoutTheCredentialsContract() {
    Object wired = ReflectionTestUtils.getField(userEmailSettingService, "emailCredentialsResolver");
    ReflectionTestUtils.setField(userEmailSettingService, "emailCredentialsResolver", null);
    try {
      IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                   () -> userEmailSettingService.authenticatorFor(emailConnector(), TEST_USER));
      assertTrue(refusal.getMessage().contains("credentials contract is not available"), "the refusal says what is missing");
    } finally {
      ReflectionTestUtils.setField(userEmailSettingService, "emailCredentialsResolver", wired);
    }
  }

  /**
   * A provider that cannot produce material for this account fails the connection
   * with its own exception, and no session is opened with anything else.
   * Mutation-verified: a fallback to the stored password opens a session and fails
   * the {@code never()}.
   */
  @Test
  void connectRefusesWhenTheProviderCannotAuthenticateTheAccount() throws ConnectorCredentialsException {
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(emailCredentialsResolver.authenticator(any(), any(), any(), any()))
        .thenThrow(new ConnectorCredentialsException("no material for this account"));
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      assertThrows(ConnectorCredentialsException.class,
                   () -> userEmailSettingService.connect(userEmailSetting().getEmailConnectorId(), TEST_USER));
      mockedSession.verify(() -> Session.getInstance(any(Properties.class), any(Authenticator.class)), never());
    }
  }

  /**
   * EXO-90555 -- a preset saved with a stray space around its IMAP host or port is used
   * trimmed, rather than looked up as a host named " imap.example.org".
   */
  @Test
  void theImapServerFieldsAreUsedTrimmed() throws MessagingException, ConnectorCredentialsException {
    EmailConnector spaced = emailConnector();
    spaced.setImapUrl(" imap.example.org ");
    spaced.setImapPort(" 993 ");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(spaced);
    when(emailCredentialsResolver.authenticator(any(), any(), any(), any())).thenReturn(new Authenticator() {
    });
    Session session = mock(Session.class);
    ArgumentCaptor<Properties> props = ArgumentCaptor.forClass(Properties.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(props.capture(), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));

      userEmailSettingService.connect(userEmailSetting().getEmailConnectorId(), TEST_USER);

      assertEquals("imap.example.org", props.getValue().getProperty("mail.imaps.host"));
      assertEquals("993", props.getValue().getProperty("mail.imaps.port"));
    }
  }

  /**
   * EXO-90548 -- a store remembers whose account (user and server) it was connected for, so the folder walk
   * and the Trash and Archive finders, handed only the store, can keep out the mailboxes
   * shared with that user. A store not connected here answers nobody.
   */
  @Test
  void aConnectedStoreRemembersItsAccount() throws MessagingException, ConnectorCredentialsException {
    EmailConnector connector = emailConnector();
    connector.setId(1L);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(connector);
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any())).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);

      Store connected = userEmailSettingService.connect(userEmailSetting().getEmailConnectorId(), TEST_USER);

      assertEquals(new UserEmailSettingService.ConnectedAccount(TEST_USER, 1L),
                   userEmailSettingService.getConnectedAccount(connected));
      assertNull(userEmailSettingService.getConnectedAccount(mock(Store.class)));
      assertNull(userEmailSettingService.getConnectedAccount(null));
    }
  }

  @Test
  void canConnect() throws TokenServiceInitializationException {
    SettingValue userEmailSettingValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(userEmailSettingValue);
    when(userEmailSettingValue.getValue()).thenReturn("{}");
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(false);
    boolean canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertFalse(canConnect);
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(null);
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertFalse(canConnect);
    EmailConnector emailConnector1 = emailConnector();
    emailConnector1.setActive(false);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector1);
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertFalse(canConnect);
    emailConnector1.setActive(true);
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertTrue(canConnect);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"2\",\"emailAddress\":\"testEmail2\",\"emailPassword\":\"testPassword2\"}");
    EmailConnector emailConnector2 = emailConnector();
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(emailConnector2);
    emailConnector2.setActive(false);
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertTrue(canConnect);
    emailConnector2.setActive(true);
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertFalse(canConnect);
    when(userEmailSettingValue.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail1\",\"emailPassword\":\"testPassword1\"}");
    canConnect = userEmailSettingService.canConnect(1L, TEST_USER);
    assertTrue(canConnect);
  }

  @Test
  void getUserEmailConnectors() {
    Locale frLocale = mock(Locale.class);
    List<EmailConnector> list = List.of(mock(EmailConnector.class));
    when(emailConnectorService.getActiveEmailConnectors()).thenReturn(list);
    userEmailSettingService.getUserEmailConnectors(frLocale, TEST_USER);
    verify(translationService).getTranslationLabelOrDefault(anyString(), anyLong(), anyString(), any(Locale.class));
  }

  /** A connection managed mode makes at login is marked as such. */
  @Test
  @SneakyThrows
  void aConnectionManagedModeMakesIsMarked() {
    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));

    ArgumentCaptor<SettingValue> mark = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY),
                               mark.capture());
    assertEquals("true", mark.getValue().getValue());
  }

  /**
   * A one-click connection the user makes clears the mark, even on the
   * connector managed mode had attached them to: it is their own choice from then on.
   */
  @Test
  @SneakyThrows
  void aOneClickConnectionTheUserMakesClearsTheMark() {
    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    verify(settingService).remove(any(Context.class),
                                  eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                                  eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY));
    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY),
                                        any(SettingValue.class));
  }

  /** A connection the user makes with their password clears the mark too. */
  @Test
  @SneakyThrows
  void aTypedConnectionClearsTheMark() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));

      userEmailSettingService.connectUserEmailSetting(userEmailSetting(), TEST_USER, false);
    }

    verify(settingService).remove(any(Context.class),
                                  eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                                  eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY));
  }

  /**
   * A user whose mark is stored reads as connected by managed mode. Kills the
   * mutants {@code == null} and a read under another key or scope.
   */
  @Test
  void aStoredMarkReadsAsAConnectionManagedModeMade() {
    doReturn(SettingValue.create("true")).when(settingService)
                                         .get(Context.USER.id(TEST_USER),
                                              UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                              UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY);

    assertTrue(userEmailSettingService.isConnectedByManagedMode(TEST_USER));
  }

  /**
   * A user with no stored mark made their own connection, which the login and a
   * managed disconnection run never delete. Kills the mutants {@code == null} and
   * {@code return true}.
   */
  @Test
  void anAbsentMarkReadsAsAConnectionTheUserMade() {
    doReturn(null).when(settingService)
                  .get(Context.USER.id(TEST_USER),
                       UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                       UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY);

    assertFalse(userEmailSettingService.isConnectedByManagedMode(TEST_USER));
  }

  /** The users managed mode attached are one query on the mark: no user document is read. */
  @Test
  void theUsersManagedModeAttachedAreOneQueryOnTheMark() {
    when(settingService.getContextsByTypeAndScopeAndSettingName("USER",
                                                                "APPLICATION",
                                                                "EMAIL_CONNECTOR_SCOPE",
                                                                UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY,
                                                                0,
                                                                Integer.MAX_VALUE))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob")));

    assertEquals(List.of("alice", "bob"), userEmailSettingService.getUsersConnectedByManagedMode());
    verify(settingService, never()).get(any(Context.class), any(Scope.class), anyString());
  }

  /**
   * The users of a connector are found from their documents alone: no
   * password is decoded and no connector is loaded, which a walk over every user
   * cannot afford.
   */
  @Test
  void theUsersOfAConnectorAreFoundWithoutDecodingOrLoadingTheConnector() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob"), Context.USER.id("carol")));
    storedDocument("alice", "{\"emailConnectorId\":\"3\",\"emailPassword\":\"cipher\"}");
    storedDocument("bob", "{\"emailConnectorId\":\"4\"}");
    when(settingService.get(Context.USER.id("carol"), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, UserEmailSettingService.USER_EMAIL_SETTING_KEY))
        .thenReturn(null);

    assertEquals(List.of("alice"), userEmailSettingService.getUserEmailSettingsByEmailConnectorId(3L));
    verifyNoInteractions(codecInitializer, emailConnectorService);
  }

  /**
   * The connected mailboxes' owners, by normalized address, read from the documents
   * alone: an address two users connected names neither, a disconnected document and an
   * unreadable one name nobody (EXO-90891).
   */
  @Test
  void theConnectedMailboxesNameTheirOwnersButNeverAShared() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob"), Context.USER.id("carol"),
                            Context.USER.id("dan"), Context.USER.id("eve"), Context.USER.id("fay")));
    storedDocument("alice", "{\"emailConnectorId\":\"3\",\"emailAddress\":\" Alice.Private@Gmail.com \",\"emailPassword\":\"cipher\"}");
    storedDocument("bob", "{\"emailConnectorId\":\"3\",\"emailAddress\":\"team@acme.org\"}");
    storedDocument("carol", "{\"emailConnectorId\":\"4\",\"emailAddress\":\"TEAM@acme.org\"}");
    storedDocument("dan", "{\"emailAddress\":\"dan@acme.org\"}");
    storedDocument("eve", "{not json");
    storedDocument("fay", "{\"emailConnectorId\":\"3\",\"emailAddress\":\"fay@acme.org\"}");

    assertEquals(Map.of("alice.private@gmail.com", "alice", "fay@acme.org", "fay"), userEmailSettingService.getConnectedMailboxOwners());
    verifyNoInteractions(codecInitializer, emailConnectorService);
  }

  /**
   * EXO-92345 -- a connected mailbox is keyed as a sender is compared: only its ASCII
   * letters are lower-cased, so a mailbox written with a lookalike letter is not keyed
   * as the address it imitates.
   */
  @Test
  void theConnectedMailboxesAreKeyedWithTheirAsciiLettersOnlyLowerCased() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("kim"), Context.USER.id("elise")));
    storedDocument("kim", "{\"emailConnectorId\":\"3\",\"emailAddress\":\"\u212aate@Acme.org\"}");
    storedDocument("elise", "{\"emailConnectorId\":\"3\",\"emailAddress\":\" \u00c9lise@Acme.org \"}");

    assertEquals(Map.of("\u212aate@acme.org", "kim", "\u00c9lise@acme.org", "elise"), userEmailSettingService.getConnectedMailboxOwners());
  }

  /**
   * A document that cannot be parsed leaves its user out of the walk; the
   * other users of the connector are still found.
   */
  @Test
  void aMalformedDocumentLeavesItsUserOutOfTheUsersOfAConnector() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob"), Context.USER.id("carol")));
    storedDocument("alice", "{\"emailConnectorId\":\"3\"}");
    storedDocument("bob", "{not a json document");
    storedDocument("carol", "{\"emailConnectorId\":\"3\"}");

    assertEquals(List.of("alice", "carol"), userEmailSettingService.getUserEmailSettingsByEmailConnectorId(3L));
  }

  private void storedDocument(String user, String json) {
    SettingValue value = mock(SettingValue.class);
    when(value.getValue()).thenReturn(json);
    when(settingService.get(Context.USER.id(user), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, UserEmailSettingService.USER_EMAIL_SETTING_KEY))
        .thenReturn(value);
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  @SneakyThrows
  private void connectThroughTheProvider(ThrowingRunnable connect) {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any())).thenReturn(mock(Authenticator.class));
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));
      connect.run();
    }
  }

  /**
   * A one-click connect on a connector whose credentials provider is not registered is
   * refused before the provider or the mail server is asked anything, and records
   * nothing: no setting, no mark, no sync, so the first attempt after the provider
   * appears connects. The refusal names the provider and is an
   * {@link IllegalStateException}, as the connect's other refusals are.
   */
  @Test
  @SneakyThrows
  void aConnectorWhoseProviderIsNotRegisteredIsRefusedBeforeAnythingIsAsked() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.isProviderMissing("bluemind-sudo")).thenReturn(true);

    CredentialsProviderMissingException refused =
                                                assertThrows(CredentialsProviderMissingException.class,
                                                             () -> userEmailSettingService.connectThroughProvider(1L,
                                                                                                                  TEST_USER,
                                                                                                                  true));

    assertInstanceOf(IllegalStateException.class, refused);
    assertEquals("bluemind-sudo", refused.getProviderName());
    verify(emailCredentialsResolver, never()).requiresUserAction(anyString());
    verify(emailCredentialsResolver, never()).targetAccount(any(), any(), any());
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
    verify(settingService, never()).remove(any(Context.class), any(Scope.class), anyString());
    verifyNoInteractions(eventPublisher);
  }

  /**
   * The one-click path: nothing is typed, so the mailbox is opened with the
   * material the <b>provider</b> produces, and the address stored is the one the
   * provider names. Verified end to end against a live BlueMind 5.7: an IMAP
   * {@code LOGIN} with the sudo session id answers {@code a OK [...] User logged in.}
   */
  @Test
  @SneakyThrows
  void connectsThroughTheProviderAndStoresTheAddressItNames() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    EmailConnector connector = providerBackedConnector();
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(connector);
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      when(store.isConnected()).thenReturn(true);

      userEmailSettingService.connectThroughProvider(1L, TEST_USER);

      // The mailbox was actually opened - answering "connected" without trying would
      // move a misconfigured technical account's failure to the first synchronisation.
      verify(store).connect();
      ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), stored.capture());
      String document = String.valueOf(stored.getValue().getValue());
      assertTrue(document.contains("eric@bm.example.org"), document);
    }
  }

  /**
   * The managed enrolment's attach: a connection the user saves while the mailbox
   * is being probed stands. The setting read again before the write names a
   * connector by then, so nothing is written and the connect says so.
   */
  @Test
  @SneakyThrows
  void aConnectionSavedDuringTheProbeIsNotReplaced() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    java.util.concurrent.atomic.AtomicBoolean saved = new java.util.concurrent.atomic.AtomicBoolean();
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> saved.get() ? SettingValue.create("{\"emailConnectorId\":\"2\",\"emailAddress\":\"eric@own.example.org\"}")
                                              : null);
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      when(store.isConnected()).thenReturn(true);
      // The user saves their own connection while the managed mailbox is probed.
      doAnswer(invocation -> {
        saved.set(true);
        return null;
      }).when(store).connect();

      assertFalse(userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));

      verify(store).connect();
      verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any());
    }
  }

  /**
   * The user's own one-click connect is not the managed attach: reconnecting to
   * the connector their stored setting already names records the new connection.
   * Kills the mutant that drops {@code byManagedMode &&} from the re-read guard.
   */
  @Test
  @SneakyThrows
  void aUserReconnectingThroughTheProviderReplacesTheirStoredConnection() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> SettingValue.create("{\"emailConnectorId\":\"1\",\"emailAddress\":\"eric@old.example.org\"}"));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      when(store.isConnected()).thenReturn(true);

      userEmailSettingService.connectThroughProvider(1L, TEST_USER);

      ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), stored.capture());
      String document = String.valueOf(stored.getValue().getValue());
      assertTrue(document.contains("eric@bm.example.org"), document);
    }
  }

  /**
   * Connecting again the account already stored - same connector, same address,
   * whatever the case - raises no account cleanup: that broadcast empties the mailbox
   * mirror and ends every share the user accepted, which a repeat one-click connect
   * must not do. The sync is still asked for.
   */
  @Test
  @SneakyThrows
  void aRepeatConnectOfTheSameAccountKeepsTheUsersMailAndShares() {
    assertConnectBroadcastsCleanup("{\"emailConnectorId\":\"1\",\"emailAddress\":\"Eric@bm.example.org\"}", false);
  }

  /**
   * A connect that changes the address is a rebind: the mirror and the shares of
   * the previous account go, through the cleanup broadcast.
   */
  @Test
  @SneakyThrows
  void aConnectToAnotherAddressCleansThePreviousAccountUp() {
    assertConnectBroadcastsCleanup("{\"emailConnectorId\":\"1\",\"emailAddress\":\"old@bm.example.org\"}", true);
  }

  /**
   * A first connect, with nothing stored, broadcasts the cleanup as before.
   */
  @Test
  @SneakyThrows
  void aFirstConnectThroughTheProviderStillBroadcastsTheCleanup() {
    assertConnectBroadcastsCleanup(null, true);
  }

  /**
   * Runs a one-click connect to {@code eric@bm.example.org} on connector 1 over the
   * given stored setting, and checks whether the account cleanup was broadcast.
   *
   * @param storedJson the stored setting document, or null for none
   * @param cleanupExpected whether the cleanup event must be published
   */
  @SneakyThrows
  private void assertConnectBroadcastsCleanup(String storedJson, boolean cleanupExpected) {
    // Pinned by hand, for the reason given in theAutoPublishPreference...: the
    // context itself can win the @Autowired resolution of the publisher.
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);
    if (storedJson != null) {
      SettingValue storedSetting = mock(SettingValue.class);
      when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                         .thenReturn(storedSetting);
      when(storedSetting.getValue()).thenReturn(storedJson);
    }
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);

      userEmailSettingService.connectThroughProvider(1L, TEST_USER);

      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
      verify(eventPublisher, cleanupExpected ? times(1) : never())
          .publishEvent(any(EmailBoxCleanupEvent.class));
      verify(eventPublisher).publishEvent(any(EmailBoxSyncEvent.class));
    }
  }

  /**
   * A connector that does expect typed credentials is refused here, and no mailbox
   * is opened: connecting it with no credentials at all would record an account
   * nobody proved anything about.
   */
  @Test
  @SneakyThrows
  void refusesToConnectThroughAProviderThatAsksTheUser() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(true);

    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    // The message matters: without it, this assertion passes on a version that lost
    // the guard and simply fails further on, for another reason.
    assertTrue(refusal.getMessage().contains("expects the user to supply"), refusal.getMessage());

    // Nothing WRITTEN: canConnect reads the existing setting, which is legitimate.
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * The one-click path keeps the access check of the typed one: a user who may not
   * connect this connector is refused before any provider is asked or anything written.
   */
  @Test
  @SneakyThrows
  void refusesToConnectThroughTheProviderWhenTheUserMayNotConnect() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    verifyNoInteractions(emailCredentialsResolver);
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /** A provider that cannot name the mailbox has nothing to connect. */
  @Test
  @SneakyThrows
  void refusesToConnectWhenTheProviderNamesNoMailbox() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn(null);

    assertThrows(IllegalArgumentException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    // Nothing WRITTEN: canConnect reads the existing setting, which is legitimate.
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * A mailbox that refuses the service account records nothing. A connection that is
   * stored and does not work is worse than one that was refused: only the first
   * looks right on screen, and the user finds out through an empty mailbox.
   */
  @Test
  @SneakyThrows
  void recordsNothingWhenTheMailboxRefusesTheServiceAccount() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new MessagingException("refused")).when(store).connect();

      IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                   () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

      // The cause travels with the refusal: it is the only thing that says why.
      assertInstanceOf(MessagingException.class, refusal.getCause());
      verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
    }
  }

  /**
   * Only a refusal becomes the connect's IllegalStateException. Any other failure
   * propagates as it is, so a caller can tell "the server said no" from "something
   * broke" - the login-time enrolment logs the first at INFO and the second at WARN
   * with its stack.
   */
  @Test
  @SneakyThrows
  void letsAFailureThatIsNotARefusalPropagate() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenThrow(new UnsupportedOperationException("boom"));

    assertThrows(UnsupportedOperationException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));
  }

  private EmailConnector providerBackedConnector() {
    EmailConnector connector = emailConnector();
    connector.setId(1L);
    connector.setAuthProviderName("bluemind-sudo");
    return connector;
  }

  private EmailConnector emailConnector() {
    return new EmailConnector(null,
                              "testName",
                              null,
                              null,
                              null,
                              "testImapUrl",
                              "8000",
                              "testSmtpUrl",
                              "9000",
                              "STARTTLS",
                              true,
                              false,
                              true,
                              "testUploadId",
                              "", null, null, null);
  }

  private UserEmailSetting userEmailSetting() {
    return new UserEmailSetting("1", "testEmail", "testPassword", null, null, 0, 0L, null, null, null, true);
  }

  /**
   * A connector deleted while a sync that had read the setting is still running
   * is refused with a sentence, before any provider is asked -- not an NPE in
   * authenticatorFor.
   */
  @Test
  @SneakyThrows
  void connectingThroughAConnectorThatNoLongerExistsIsRefusedBeforeAnyProviderIsAsked() {
    when(emailConnectorService.getEmailConnector(42L)).thenReturn(null);

    MessagingException refused = assertThrows(MessagingException.class, () -> userEmailSettingService.connect("42", TEST_USER));

    assertEquals("No email connector 42", refused.getMessage());
    verifyNoInteractions(emailCredentialsResolver);
  }

  /**
   * EXO-89649. A mailbox that refuses the provider's material once - a kept BlueMind
   * session BlueMind has since dropped - is opened on the second attempt, after exactly
   * one invalidation, with material produced again.
   */
  @Test
  @SneakyThrows
  void retriesTheMailboxOnceWithFreshMaterialAfterARefusal() {
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.retriesAfterRefusal("bluemind-sudo")).thenReturn(true);
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any())).thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new jakarta.mail.AuthenticationFailedException("AUTHENTICATIONFAILED")).doNothing().when(store).connect();

      assertSame(store, userEmailSettingService.connect("1", TEST_USER));

      verify(emailCredentialsResolver, times(1)).invalidate(1L, "bluemind-sudo", TEST_USER, ConnectorCredentialsChannel.IMAP);
      verify(emailCredentialsResolver, times(2)).authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any());
      verify(store, times(2)).connect();
    }
  }

  /** EXO-89649. A second refusal is the answer: no third attempt, no second invalidation. */
  @Test
  @SneakyThrows
  void doesNotLoopOnAMailboxThatKeepsRefusing() {
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.retriesAfterRefusal("bluemind-sudo")).thenReturn(true);
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any())).thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new jakarta.mail.AuthenticationFailedException("AUTHENTICATIONFAILED")).when(store).connect();

      assertThrows(jakarta.mail.AuthenticationFailedException.class, () -> userEmailSettingService.connect("1", TEST_USER));

      verify(emailCredentialsResolver, times(1)).invalidate(any(), any(), any(), any());
      verify(store, times(2)).connect();
    }
  }

  /** EXO-89649. A network failure proves nothing about the material: nothing is invalidated. */
  @Test
  @SneakyThrows
  void aNetworkFailureInvalidatesNothing() {
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any())).thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new MessagingException("Connection timed out")).when(store).connect();

      assertThrows(MessagingException.class, () -> userEmailSettingService.connect("1", TEST_USER));

      verify(emailCredentialsResolver, never()).invalidate(any(), any(), any(), any());
      verify(store, times(1)).connect();
    }
  }

  /**
   * EXO-89649. A provider carrying what the user typed is never retried: it would hand
   * the same password back, a second refusal against the user's own account.
   */
  @Test
  @SneakyThrows
  void neverRetriesWithAProviderThatCannotRefreshItsMaterial() {
    EmailConnector personal = providerBackedConnector();
    personal.setAuthProviderName("personal");
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(personal);
    when(emailCredentialsResolver.retriesAfterRefusal("personal")).thenReturn(false);
    when(emailCredentialsResolver.authenticator(eq(1L), eq("personal"), eq(TEST_USER), any())).thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new jakarta.mail.AuthenticationFailedException("AUTHENTICATIONFAILED")).when(store).connect();

      assertThrows(jakarta.mail.AuthenticationFailedException.class, () -> userEmailSettingService.connect("1", TEST_USER));

      verify(store, times(1)).connect();
      verify(emailCredentialsResolver, never()).invalidate(any(), any(), any(), any());
    }
  }
  /**
   * EXO-90836. A user managed mode governs cannot disconnect: nothing is removed, no
   * cleanup is announced.
   */
  @Test
  @SneakyThrows
  void aGovernedUserCannotDisconnect() {
    doThrow(new ManagedConnectionLockedException()).when(emailManagedModeService).checkUserMayChangeConnection(TEST_USER, null);

    assertThrows(ManagedConnectionLockedException.class, () -> userEmailSettingService.disconnectUserEmailSetting(TEST_USER));

    verify(settingService, never()).remove(any(Context.class), any(Scope.class), anyString());
    verifyNoInteractions(eventPublisher, emailSignatureService);
  }

  /**
   * EXO-90836. The user-facing disconnection runs in its own transaction and rolls back
   * on any exception: the removal it delegates to is a private method, so without this
   * annotation the {@code BEFORE_COMMIT} account-cleanup listeners would run in none;
   * the AI filter cleanup ({@code EmailFilterAiCleanupListener},
   * {@code AFTER_COMPLETION}) runs once it has ended, committed or rolled back. The
   * setting removals
   * and the set-aside commit on their own either way, in the kernel transaction of
   * SettingService's own {@code @ExoTransactional} writes.
   * Pins the annotation-removed mutant, which a call made by hand cannot kill.
   */
  @Test
  @SneakyThrows
  void theUserFacingDisconnectionRunsInItsOwnTransaction() {
    Transactional transactional = UserEmailSettingService.class.getMethod("disconnectUserEmailSetting", String.class)
                                                               .getAnnotation(Transactional.class);

    assertNotNull(transactional);
    assertEquals(Propagation.REQUIRES_NEW, transactional.propagation());
    assertArrayEquals(new Class<?>[] { Exception.class }, transactional.rollbackFor());
  }

  /**
   * EXO-90836. Any other user's disconnection goes through, the guard asked with no
   * target connector.
   */
  @Test
  @SneakyThrows
  void anUngovernedUserDisconnects() {
    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);

    verify(emailManagedModeService).checkUserMayChangeConnection(TEST_USER, null);
    verify(settingService).remove(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY));
    verify(emailSignatureService).deleteEmailSignature(TEST_USER);
  }

  /**
   * EXO-90836. A governed user cannot connect with typed credentials, whatever the
   * connector: the refusal comes before the mail server is asked and nothing is stored.
   */
  @Test
  @SneakyThrows
  void aGovernedUserCannotConnectWithTypedCredentials() {
    doThrow(new ManagedConnectionLockedException()).when(emailManagedModeService).checkUserMayChangeConnection(TEST_USER, null);
    UserEmailSetting posted = new UserEmailSetting();
    posted.setEmailConnectorId("1");
    posted.setEmailAddress("eric@own.example.org");
    posted.setEmailPassword("secret");

    assertThrows(ManagedConnectionLockedException.class,
                 () -> userEmailSettingService.connectUserEmailSetting(posted, TEST_USER, true));

    verifyNoInteractions(featureService, emailConnectorService, eventPublisher);
    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any(SettingValue.class));
  }

  /**
   * EXO-90836. A governed user's one-click connect to another connector is refused
   * before anything is asked.
   */
  @Test
  @SneakyThrows
  void aGovernedUserCannotConnectAnotherConnector() {
    doThrow(new ManagedConnectionLockedException()).when(emailManagedModeService).checkUserMayChangeConnection(TEST_USER, 1L);

    assertThrows(ManagedConnectionLockedException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    verifyNoInteractions(featureService, emailConnectorService, emailCredentialsResolver, eventPublisher);
  }

  /**
   * EXO-90836. A governed user's own one-click connect to the designated connector is
   * marked as made by managed mode, as the login-time attachment is.
   */
  @Test
  @SneakyThrows
  void aGovernedUsersConnectionToTheDesignatedConnectorIsMarked() {
    when(emailManagedModeService.checkUserMayChangeConnection(TEST_USER, 1L)).thenReturn(1L);

    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    ArgumentCaptor<SettingValue> mark = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY),
                               mark.capture());
    assertEquals("true", mark.getValue().getValue());
  }

  /**
   * EXO-90836. A governed user's own one-click connect replaces a stored setting that
   * names another connector an administrator has since deactivated - the case the
   * settings page offers the managed Connect for - instead of giving up silently: the
   * designated mailbox is recorded and marked, and the account cleanup is announced.
   */
  @Test
  @SneakyThrows
  void aGovernedUsersConnectReplacesASettingOnADeactivatedConnector() {
    when(emailManagedModeService.checkUserMayChangeConnection(TEST_USER, 1L)).thenReturn(1L);
    EmailConnector deactivated = emailConnector();
    deactivated.setId(2L);
    deactivated.setActive(false);
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(deactivated);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> SettingValue.create("{\"emailConnectorId\":\"2\",\"emailAddress\":\"eric@own.example.org\"}"));

    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               stored.capture());
    String document = String.valueOf(stored.getValue().getValue());
    assertTrue(document.contains("\"emailConnectorId\":\"1\""), document);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY),
                               any(SettingValue.class));
    verify(eventPublisher).publishEvent(any(EmailBoxCleanupEvent.class));
  }

  /**
   * EXO-90836. The switch at login replaces a connection on another, active connector -
   * the very case the one-mailbox rule refuses a user - records the designated mailbox,
   * marks it, and announces the account cleanup, since the account changed.
   */
  @Test
  @SneakyThrows
  void aSwitchReplacesAConnectionOnAnotherActiveConnector() {
    EmailConnector other = emailConnector();
    other.setId(2L);
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(other);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> SettingValue.create("{\"emailConnectorId\":\"2\",\"emailAddress\":\"eric@own.example.org\"}"));

    connectThroughTheProvider(() -> assertTrue(userEmailSettingService.switchThroughProvider(1L, TEST_USER)));

    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               stored.capture());
    String document = String.valueOf(stored.getValue().getValue());
    assertTrue(document.contains("eric@bm.example.org"), document);
    assertTrue(document.contains("\"emailConnectorId\":\"1\""), document);
    verify(settingService).set(any(Context.class),
                               any(Scope.class),
                               eq(UserEmailSettingService.CONNECTED_BY_MANAGED_MODE_KEY),
                               any(SettingValue.class));
    verify(eventPublisher).publishEvent(any(EmailBoxCleanupEvent.class));
    // The one-mailbox rule is the plain connect's: that path refuses this user.
    assertFalse(userEmailSettingService.canConnect(1L, TEST_USER));
  }

  /**
   * EXO-90836. A switch whose designated mailbox refuses writes nothing: the previous
   * connection stays as it was.
   */
  @Test
  @SneakyThrows
  void aRefusedSwitchKeepsThePreviousConnection() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      doThrow(new MessagingException("refused")).when(store).connect();

      assertThrows(IllegalStateException.class, () -> userEmailSettingService.switchThroughProvider(1L, TEST_USER));

      verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any());
      verify(settingService, never()).remove(any(Context.class), any(Scope.class), anyString());
      verifyNoInteractions(eventPublisher);
    }
  }

  /**
   * EXO-90836. A switch finds the designated connector already stored by the time of
   * the write - a concurrent switch of the same user - and writes nothing.
   */
  @Test
  @SneakyThrows
  void aSwitchToTheConnectorAlreadyStoredWritesNothing() {
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> SettingValue.create("{\"emailConnectorId\":\"1\",\"emailAddress\":\"eric@bm.example.org\"}"));

    connectThroughTheProvider(() -> assertFalse(userEmailSettingService.switchThroughProvider(1L, TEST_USER)));

    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any());
  }

  /**
   * EXO-90836. The user's own screens read whether managed mode keeps them on a
   * connector, and which; a user it does not govern reads neither.
   */
  @Test
  void theScreensReadWhetherManagedModeKeepsTheUser() {
    when(emailManagedModeService.designatedConnectorFor(TEST_USER)).thenReturn(7L);

    UserEmailSetting managed = userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER);

    assertTrue(managed.isManaged());
    assertEquals(7L, managed.getManagedConnectorId());

    when(emailManagedModeService.designatedConnectorFor(TEST_USER)).thenReturn(null);

    UserEmailSetting free = userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER);

    assertFalse(free.isManaged());
    assertNull(free.getManagedConnectorId());
  }

  /**
   * EXO-91017. A connection managed mode makes, whose provider says the remote authority
   * refused the account it named for the user, records the refusal against the connector
   * and that address, and still fails as before.
   */
  @Test
  @SneakyThrows
  void aManagedConnectionWhoseTargetIsRefusedRecordsTheRefusal() {
    givenTheProviderRefusesTheTarget();

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));

    assertEquals("1:eric@bm.example.org", recordedRefusal());
  }

  /** EXO-91017. The click of a user managed mode governs is a connection managed mode makes. */
  @Test
  @SneakyThrows
  void aGovernedUsersClickWhoseTargetIsRefusedRecordsTheRefusal() {
    givenTheProviderRefusesTheTarget();
    when(emailManagedModeService.checkUserMayChangeConnection(TEST_USER, 1L)).thenReturn(1L);

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    assertEquals("1:eric@bm.example.org", recordedRefusal());
  }

  /** EXO-91017. A connection the user makes outside managed mode records no refusal. */
  @Test
  @SneakyThrows
  void aConnectionOutsideManagedModeWhoseTargetIsRefusedRecordsNothing() {
    givenTheProviderRefusesTheTarget();

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    assertNoRefusalRecorded();
  }

  /**
   * EXO-91017. Any other failure to produce credentials - an unreachable authority, a
   * refused technical account - is the connector's, not this user's: nothing recorded.
   */
  @Test
  @SneakyThrows
  void aManagedConnectionWhoseCredentialsCannotBeProducedRecordsNothing() {
    givenTheProviderBackedConnector();
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenThrow(new ConnectorCredentialsException("BlueMind did not answer in time"));

    assertThrows(IllegalStateException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));

    assertNoRefusalRecorded();
  }

  /**
   * EXO-91017. A provider that names no mailbox, on a connection managed mode makes,
   * records a refusal with no address; outside managed mode, nothing.
   */
  @Test
  @SneakyThrows
  void aProviderNamingNoMailboxRecordsARefusalOnlyForManagedMode() {
    givenTheProviderBackedConnector();
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn(" ");

    assertThrows(IllegalArgumentException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));
    assertNoRefusalRecorded();

    assertThrows(IllegalArgumentException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));
    assertEquals("1:", recordedRefusal());
  }

  /** EXO-91017. A connection that succeeds, by managed mode or by the user, clears the refusal. */
  @Test
  @SneakyThrows
  void aSuccessfulConnectionClearsTheRefusal() {
    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER, true));

    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.MANAGED_REFUSED_KEY);
  }

  /** EXO-91017. A connection the user makes with their password clears the refusal too. */
  @Test
  @SneakyThrows
  void aTypedConnectionClearsTheRefusal() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));

      userEmailSettingService.connectUserEmailSetting(userEmailSetting(), TEST_USER, false);
    }

    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.MANAGED_REFUSED_KEY);
  }

  /**
   * EXO-91017. The screens read the refusal for the designated connector while the
   * provider names the same address, without case; another connector, another address,
   * or none recorded, and the connection is offered again.
   */
  @Test
  @SneakyThrows
  void theScreensReadTheRefusalWhileTheConnectorAndTheAddressAreTheSame() {
    EmailConnector designated = providerBackedConnector();
    designated.setId(7L);
    when(emailConnectorService.getEmailConnector(7L)).thenReturn(designated);
    when(emailManagedModeService.designatedConnectorFor(TEST_USER)).thenReturn(7L);
    when(emailCredentialsResolver.targetAccount(7L, "bluemind-sudo", TEST_USER)).thenReturn("Eric@BM.example.org");

    givenRefusalStored("7:eric@bm.example.org");
    assertTrue(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());

    givenRefusalStored("8:eric@bm.example.org");
    assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());

    givenRefusalStored("7:eric@bm.example.org");
    when(emailCredentialsResolver.targetAccount(7L, "bluemind-sudo", TEST_USER)).thenReturn("eric.new@bm.example.org");
    assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());

    givenRefusalStored("7:");
    when(emailCredentialsResolver.targetAccount(7L, "bluemind-sudo", TEST_USER)).thenReturn(null);
    assertTrue(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());

    when(emailCredentialsResolver.targetAccount(7L, "bluemind-sudo", TEST_USER))
        .thenThrow(new ConnectorCredentialsException("no provider"));
    assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());

    when(emailManagedModeService.designatedConnectorFor(TEST_USER)).thenReturn(null);
    assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());
  }

  /** EXO-91017. No record, or one that cannot be read, is no refusal; nothing else is asked. */
  @Test
  void theScreensReadNoRefusalFromNothingOrAnUnreadableRecord() {
    when(emailManagedModeService.designatedConnectorFor(TEST_USER)).thenReturn(7L);

    assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused());
    for (String stored : List.of("", "eric@bm.example.org", ":eric@bm.example.org", "seven:eric@bm.example.org")) {
      givenRefusalStored(stored);
      assertFalse(userEmailSettingService.getUserEmailSettingWithManagedMode(TEST_USER).isRefused(), stored);
    }
    verifyNoInteractions(emailCredentialsResolver);
  }

  @SneakyThrows
  private void givenTheProviderBackedConnector() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
  }

  @SneakyThrows
  private void givenTheProviderRefusesTheTarget() {
    givenTheProviderBackedConnector();
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenThrow(new ConnectorTargetRefusedException("BlueMind refused to act as eric@bm.example.org: status Bad, no message",
                                                       null));
  }

  /**
   * EXO-91017. A change of the connector's authentication forgets the refusals recorded on
   * it, and only those: a refusal on another connector - one whose id merely starts with
   * the same digit included - and an unreadable record stay.
   */
  @Test
  void aChangedAuthenticationForgetsOnlyTheRefusalsOfThatConnector() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                Scope.APPLICATION.getName(),
                                                                EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                UserEmailSettingService.MANAGED_REFUSED_KEY,
                                                                0,
                                                                Integer.MAX_VALUE))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob"), Context.USER.id("carol"), Context.USER.id("dave")));
    givenRefusalStored("alice", "1:alice@bm.example.org");
    givenRefusalStored("bob", "10:bob@bm.example.org");
    givenRefusalStored("carol", "1:");
    givenRefusalStored("dave", "one:dave@bm.example.org");

    userEmailSettingService.forgetManagedRefusalsOn(1L);

    for (String forgotten : List.of("alice", "carol")) {
      verify(settingService).remove(Context.USER.id(forgotten),
                                    UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                    UserEmailSettingService.MANAGED_REFUSED_KEY);
    }
    for (String kept : List.of("bob", "dave")) {
      verify(settingService, never()).remove(Context.USER.id(kept),
                                             UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                             UserEmailSettingService.MANAGED_REFUSED_KEY);
    }
  }

  private void givenRefusalStored(String stored) {
    givenRefusalStored(TEST_USER, stored);
  }

  private void givenRefusalStored(String username, String stored) {
    doReturn(SettingValue.create(stored)).when(settingService)
                                         .get(Context.USER.id(username),
                                              UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                              UserEmailSettingService.MANAGED_REFUSED_KEY);
  }

  @SuppressWarnings({ "rawtypes" })
  private String recordedRefusal() {
    ArgumentCaptor<SettingValue> value = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(UserEmailSettingService.MANAGED_REFUSED_KEY),
                               value.capture());
    return (String) value.getValue().getValue();
  }

  private void assertNoRefusalRecorded() {
    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.MANAGED_REFUSED_KEY),
                                        any(SettingValue.class));
  }

  /** The stored setting of the preference tests: every preference set, on connector 1. */
  private static final String STORED_WITH_PREFERENCES = "{\"emailConnectorId\":\"1\",\"emailAddress\":\"%s\","
      + "\"notifyAllCategories\":false,\"notifyCategories\":[3,4],\"defaultCategoryView\":5,"
      + "\"carddavEnabled\":true,\"carddavAutoPublish\":true}";

  /**
   * EXO-90824. Reconnecting the same account from the connection drawer, which posts the
   * account and the password only, keeps the notification choice, the default view and
   * the address-book options.
   */
  @Test
  @SneakyThrows
  void aTypedReconnectionOfTheSameAccountKeepsThePreferences() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "testEmail"));

    connectWithTypedCredentials(userEmailSetting());

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertEquals(Boolean.TRUE, written.getCarddavEnabled());
    assertEquals(Boolean.TRUE, written.getCarddavAutoPublish());
  }

  /**
   * EXO-90824. Connecting another account keeps the notification choice and the default
   * view, which name the add-on's own categories, and leaves the address-book options
   * unset: they were about the previous account's address book.
   */
  @Test
  @SneakyThrows
  void aTypedConnectionOfAnotherAccountKeepsTheCategoryPreferencesOnly() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "previous@example.org"));

    connectWithTypedCredentials(userEmailSetting());

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
  }

  /**
   * EXO-90824. The one-click connect - the user's click and managed mode alike - builds
   * the account from the provider and keeps the same preferences; the address matches
   * without case, as mail servers treat it.
   */
  @Test
  @SneakyThrows
  void aOneClickReconnectionOfTheSameAccountKeepsThePreferences() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "Eric@BM.example.org"));

    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertEquals(Boolean.TRUE, written.getCarddavEnabled());
    assertEquals(Boolean.TRUE, written.getCarddavAutoPublish());
  }

  /** EXO-90824. A one-click connect of another account drops the address-book options. */
  @Test
  @SneakyThrows
  void aOneClickConnectionOfAnotherAccountDropsTheAddressBookOptions() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "previous@bm.example.org"));

    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
  }

  /**
   * EXO-90824. The switch at login to the designated connector always changes the
   * connector: it keeps the category preferences and drops the address-book options.
   */
  @Test
  @SneakyThrows
  void aSwitchToTheDesignatedConnectorKeepsTheCategoryPreferencesOnly() {
    EmailConnector other = emailConnector();
    other.setId(2L);
    when(emailConnectorService.getEmailConnector(2L)).thenReturn(other);
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "eric@bm.example.org").replace("\"emailConnectorId\":\"1\"",
                                                                                                   "\"emailConnectorId\":\"2\""));

    connectThroughTheProvider(() -> assertTrue(userEmailSettingService.switchThroughProvider(1L, TEST_USER)));

    UserEmailSettingEntity written = writtenSetting();
    assertEquals("1", written.getEmailConnectorId());
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
  }

  /** EXO-90824. A first connection has nothing stored to keep. */
  @Test
  @SneakyThrows
  void aFirstConnectionHasNoPreferences() {
    connectWithTypedCredentials(userEmailSetting());

    UserEmailSettingEntity written = writtenSetting();
    assertNull(written.getNotifyAllCategories());
    assertNull(written.getNotifyCategories());
    assertNull(written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
  }

  /**
   * EXO-90824. The same address on another connector is another account: the
   * address-book options are dropped there too.
   */
  @Test
  @SneakyThrows
  void theSameAddressOnAnotherConnectorDropsTheAddressBookOptions() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "testEmail").replace("\"emailConnectorId\":\"1\"",
                                                                                          "\"emailConnectorId\":\"2\""));

    connectWithTypedCredentials(userEmailSetting());

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(5L, written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
  }

  /** EXO-90824. A preference the connection states is written as stated, never replaced. */
  @Test
  @SneakyThrows
  void aPreferenceTheConnectionStatesIsNotReplaced() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "testEmail"));
    UserEmailSetting posted = userEmailSetting();
    posted.setNotifyAllCategories(Boolean.TRUE);
    posted.setNotifyCategories(List.of(9L));
    posted.setDefaultCategoryView(8L);
    posted.setCarddavEnabled(Boolean.FALSE);
    posted.setCarddavAutoPublish(Boolean.FALSE);

    connectWithTypedCredentials(posted);

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.TRUE, written.getNotifyAllCategories());
    assertEquals(List.of(9L), written.getNotifyCategories());
    assertEquals(8L, written.getDefaultCategoryView());
    assertEquals(Boolean.FALSE, written.getCarddavEnabled());
    assertEquals(Boolean.FALSE, written.getCarddavAutoPublish());
  }

  @SneakyThrows
  private void connectWithTypedCredentials(UserEmailSetting posted) {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      when(session.getStore()).thenReturn(mock(Store.class));
      userEmailSettingService.connectUserEmailSetting(posted, TEST_USER, false);
    }
  }

  @SuppressWarnings("rawtypes")
  private UserEmailSettingEntity writtenSetting() {
    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                               written.capture());
    return JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
  }

  /**
   * EXO-90824. A user's own disconnection sets aside the account and its preferences,
   * with no credential, for the next connection to keep.
   */
  @Test
  @SneakyThrows
  void aUserDisconnectionSetsAsideThePreferences() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "eric@bm.example.org"));

    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);

    UserEmailSettingEntity setAside = setAsidePreferences();
    assertEquals("1", setAside.getEmailConnectorId());
    assertEquals("eric@bm.example.org", setAside.getEmailAddress());
    assertNull(setAside.getEmailPassword());
    assertEquals(Boolean.FALSE, setAside.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), setAside.getNotifyCategories());
    assertEquals(5L, setAside.getDefaultCategoryView());
    assertEquals(Boolean.TRUE, setAside.getCarddavEnabled());
    assertEquals(Boolean.TRUE, setAside.getCarddavAutoPublish());
    verify(settingService).remove(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY));
  }

  /** EXO-90824. A user with no mailbox who disconnects sets nothing aside. */
  @Test
  @SneakyThrows
  void aDisconnectionWithNoSettingSetsNothingAside() {
    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);

    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY),
                                        any(SettingValue.class));
    verify(settingService, never()).remove(any(Context.class),
                                           any(Scope.class),
                                           eq(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY));
  }

  /**
   * EXO-90824. A user's disconnection whose stored document cannot be parsed still
   * removes it, and sets nothing aside.
   */
  @Test
  @SneakyThrows
  void aDisconnectionOfAnUnreadableSettingRemovesItAndSetsNothingAside() {
    storedDocument(TEST_USER, "{not json");

    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);

    verify(settingService).remove(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY));
    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY),
                                        any(SettingValue.class));
  }

  /**
   * EXO-90824. The PO's scenario: on a one-click connector the user reconnects by
   * disconnecting and connecting again, and keeps every preference of that account. The
   * preferences set aside are then forgotten.
   */
  @Test
  @SneakyThrows
  void aOneClickConnectionAfterTheUsersDisconnectionKeepsThePreferences() {
    preferencesSetAside(String.format(STORED_WITH_PREFERENCES, "Eric@BM.example.org"));

    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertEquals(Boolean.TRUE, written.getCarddavEnabled());
    assertEquals(Boolean.TRUE, written.getCarddavAutoPublish());
    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY);
  }

  /**
   * EXO-90824. A typed connection of another account after the user's disconnection keeps
   * the category preferences and leaves the address-book options unset.
   */
  @Test
  @SneakyThrows
  void aTypedConnectionOfAnotherAccountAfterTheUsersDisconnectionKeepsTheCategoryPreferencesOnly() {
    preferencesSetAside(String.format(STORED_WITH_PREFERENCES, "previous@example.org"));

    connectWithTypedCredentials(userEmailSetting());

    UserEmailSettingEntity written = writtenSetting();
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertNull(written.getCarddavEnabled());
    assertNull(written.getCarddavAutoPublish());
    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY);
  }

  /**
   * EXO-90824. A connected user's stored setting wins over preferences an earlier
   * disconnection set aside.
   */
  @Test
  @SneakyThrows
  void theStoredSettingWinsOverPreferencesSetAside() {
    storedDocument(TEST_USER, String.format(STORED_WITH_PREFERENCES, "testEmail"));
    // Lenient: a connected user's connection never reads what a disconnection set aside.
    SettingValue setAside = mock(SettingValue.class);
    lenient().when(setAside.getValue())
             .thenReturn(String.format(STORED_WITH_PREFERENCES, "testEmail").replace("\"defaultCategoryView\":5",
                                                                                     "\"defaultCategoryView\":7"));
    lenient().when(settingService.get(Context.USER.id(TEST_USER),
                                      UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                      UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY))
             .thenReturn(setAside);

    connectWithTypedCredentials(userEmailSetting());

    assertEquals(5L, writtenSetting().getDefaultCategoryView());
  }

  /**
   * EXO-90824. A disconnection by the platform forgets the preferences set aside and sets
   * none aside itself.
   */
  @Test
  void aDisconnectionByThePlatformSetsNothingAside() {
    ReflectionTestUtils.setField(userEmailSettingService, "eventPublisher", eventPublisher);

    userEmailSettingService.deleteUserEmailSetting(TEST_USER);

    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY);
    verify(settingService, never()).set(any(Context.class),
                                        any(Scope.class),
                                        eq(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY),
                                        any(SettingValue.class));
  }

  /**
   * EXO-90824. The PO's scenario end to end, over a setting store that keeps what is
   * written: the user disconnects, then connects again in one click, and gets every
   * preference of that account back, with nothing left set aside.
   */
  @Test
  @SneakyThrows
  void aDisconnectionThenAOneClickConnectionKeepsThePreferences() {
    Map<String, String> settings = settingStore();

    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);
    assertNull(settings.get(UserEmailSettingService.USER_EMAIL_SETTING_KEY));
    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    assertThePreferencesAreKept(settings);
  }

  /**
   * EXO-90824. A second disconnection - a double click on Disconnect, a client retry -
   * finds nothing connected and leaves what the first one set aside, so the connection
   * that follows still gets every preference back.
   */
  @Test
  @SneakyThrows
  void aSecondDisconnectionKeepsWhatTheFirstSetAside() {
    Map<String, String> settings = settingStore();

    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);
    userEmailSettingService.disconnectUserEmailSetting(TEST_USER);
    connectThroughTheProvider(() -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    assertThePreferencesAreKept(settings);
  }

  /**
   * A setting store that keeps what is written, holding a connected user's setting.
   *
   * @return the store, by setting key
   */
  @SuppressWarnings({ "rawtypes", "unchecked" })
  private Map<String, String> settingStore() {
    Map<String, String> settings = new java.util.HashMap<>();
    settings.put(UserEmailSettingService.USER_EMAIL_SETTING_KEY,
                 String.format(STORED_WITH_PREFERENCES, "eric@bm.example.org"));
    doAnswer(invocation -> settings.put(invocation.getArgument(2),
                                        String.valueOf(((SettingValue) invocation.getArgument(3)).getValue())))
        .when(settingService)
        .set(eq(Context.USER.id(TEST_USER)), eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE), anyString(), any(SettingValue.class));
    doAnswer(invocation -> settings.remove(invocation.getArgument(2)))
        .when(settingService)
        .remove(eq(Context.USER.id(TEST_USER)), eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE), anyString());
    when(settingService.get(eq(Context.USER.id(TEST_USER)), eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE), anyString()))
        .thenAnswer(invocation -> {
          String value = settings.get(invocation.getArgument(2));
          return value == null ? null : SettingValue.create(value);
        });

    return settings;
  }

  private void assertThePreferencesAreKept(Map<String, String> settings) {
    UserEmailSettingEntity written = JsonUtils.fromJsonString(settings.get(UserEmailSettingService.USER_EMAIL_SETTING_KEY),
                                                              UserEmailSettingEntity.class);
    assertEquals("eric@bm.example.org", written.getEmailAddress());
    assertEquals(Boolean.FALSE, written.getNotifyAllCategories());
    assertEquals(List.of(3L, 4L), written.getNotifyCategories());
    assertEquals(5L, written.getDefaultCategoryView());
    assertEquals(Boolean.TRUE, written.getCarddavEnabled());
    assertEquals(Boolean.TRUE, written.getCarddavAutoPublish());
    assertNull(settings.get(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY));
  }

  private void preferencesSetAside(String json) {
    SettingValue value = mock(SettingValue.class);
    when(value.getValue()).thenReturn(json);
    when(settingService.get(Context.USER.id(TEST_USER),
                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY)).thenReturn(value);
  }

  @SuppressWarnings("rawtypes")
  private UserEmailSettingEntity setAsidePreferences() {
    ArgumentCaptor<SettingValue> setAside = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(UserEmailSettingService.DISCONNECTED_PREFERENCES_KEY),
                               setAside.capture());
    return JsonUtils.fromJsonString(setAside.getValue().getValue().toString(), UserEmailSettingEntity.class);
  }

  @ParameterizedTest
  @ValueSource(strings = { "+7", "007", "7" })
  void aWriteThatIsNotAConnectionStoresTheIdAsGiven(String posted) throws TokenServiceInitializationException {
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    UserEmailSetting model = userEmailSetting();
    model.setEmailConnectorId(posted);

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), stored.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(stored.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertEquals(posted, persisted.getEmailConnectorId());
  }

  /**
   * The sync's status update reads the setting and writes it back: an id stored in
   * another form keeps that form, so the upgrade's selection still lists the user.
   * Killed by the mutant that canonicalises the id on every write.
   */
  @Test
  void aSyncStatusWriteKeepsAnIdInAnotherFormForTheUpgradeToFind() throws TokenServiceInitializationException {
    when(codecInitializer.getCodec()).thenReturn(mock(AbstractCodec.class));
    storedDocument("alice", "{\"emailConnectorId\":\"007\",\"emailAddress\":\"a@b.c\"}");
    UserEmailSetting read = userEmailSettingService.getUserEmailSetting("alice");
    read.setEmailSyncFailedAttemps(1);

    userEmailSettingService.setUserEmailSetting(read, "alice", false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    String writtenJson = written.getValue().getValue().toString();
    assertEquals("007", JsonUtils.fromJsonString(writtenJson, UserEmailSettingEntity.class).getEmailConnectorId());
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice")));
    storedDocument("alice", writtenJson);
    assertEquals(List.of("alice"), userEmailSettingService.getUsersWithNonCanonicalConnectorId());
  }

  @ParameterizedTest
  @ValueSource(strings = { "+7", "007" })
  void theUsersOfAConnectorIncludeThoseWhoseStoredIdIsInAnotherForm(String storedId) throws TokenServiceInitializationException {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice"), Context.USER.id("bob")));
    storedDocument("alice", "{\"emailConnectorId\":\"" + storedId + "\"}");
    storedDocument("bob", "{\"emailConnectorId\":\"8\"}");

    assertEquals(List.of("alice"), userEmailSettingService.getUserEmailSettingsByEmailConnectorId(7L));
  }

  @Test
  void theUsersToDisconnectAreThoseWhoseStoredIdIsANumberInAnotherForm() {
    when(settingService.getContextsByTypeAndScopeAndSettingName(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
        .thenReturn(List.of(Context.USER.id("alice"),
                            Context.USER.id("bob"),
                            Context.USER.id("carol"),
                            Context.USER.id("dave"),
                            Context.USER.id("erin"),
                            Context.USER.id("frank"),
                            Context.USER.id("grace")));
    storedDocument("alice", "{\"emailConnectorId\":\"007\"}");
    storedDocument("bob", "{\"emailConnectorId\":\"7\"}");
    storedDocument("carol", "{\"emailConnectorId\":\"+8\"}");
    storedDocument("dave", "{\"emailConnectorId\":\"exchange\"}");
    storedDocument("erin", "{}");
    storedDocument("frank", "not json");
    when(settingService.get(Context.USER.id("grace"), UserEmailSettingService.EMAIL_CONNECTOR_SCOPE, UserEmailSettingService.USER_EMAIL_SETTING_KEY))
        .thenThrow(new IllegalStateException("db down"));

    // the canonical id, a name that is no number, a document with no id and one that is
    // not JSON are left alone; a user whose read fails is selected, for the run to count
    assertEquals(List.of("alice", "carol", "grace"), userEmailSettingService.getUsersWithNonCanonicalConnectorId());
  }

  @Test
  @SneakyThrows
  void aStoredIdInAnotherFormIsRefusedUntilTheUpgradeDisconnectsTheUserOrTheConnectorIsDeactivated() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    EmailConnector seven = new EmailConnector();
    seven.setId(7L);
    seven.setActive(true);
    when(emailConnectorService.getEmailConnector(7L)).thenReturn(seven);
    storedDocument(TEST_USER, "{\"emailConnectorId\":\"007\",\"emailAddress\":\"a@b.c\"}");

    // as when stored ids were compared as text: their sync, send and settings stay refused
    assertFalse(userEmailSettingService.canConnect(7L, TEST_USER));
  }

  @Test
  @SneakyThrows
  void aConnectThroughTheProviderIsRefusedWhileTheStoredIdIsInAnotherForm() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    storedDocument(TEST_USER, "{\"emailConnectorId\":\"+1\",\"emailAddress\":\"Eric@bm.example.org\"}");

    assertThrows(IllegalAccessException.class, () -> userEmailSettingService.connectThroughProvider(1L, TEST_USER));

    verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any());
  }

  @Test
  @SneakyThrows
  void aSwitchOvertakenByAConnectionStoredWithAnotherFormOfTheIdRecordsNothing() {
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(providerBackedConnector());
    when(emailCredentialsResolver.requiresUserAction("bluemind-sudo")).thenReturn(false);
    when(emailCredentialsResolver.targetAccount(1L, "bluemind-sudo", TEST_USER)).thenReturn("eric@bm.example.org");
    when(emailCredentialsResolver.authenticator(eq(1L), eq("bluemind-sudo"), eq(TEST_USER), any()))
        .thenReturn(mock(Authenticator.class));
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
        .thenAnswer(invocation -> SettingValue.create("{\"emailConnectorId\":\"001\",\"emailAddress\":\"eric@own.example.org\"}"));
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);
      when(store.isConnected()).thenReturn(true);

      assertFalse(userEmailSettingService.switchThroughProvider(1L, TEST_USER));

      verify(settingService, never()).set(any(Context.class), any(Scope.class), anyString(), any());
    }
  }

  @Test
  @SneakyThrows
  void aBlankPasswordAndTheAddressBookChoiceAreKeptWhateverFormTheIdIsPostedIn() {
    SettingValue storedValue = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenReturn(storedValue);
    when(storedValue.getValue()).thenReturn("{\"emailConnectorId\":\"1\",\"emailAddress\":\"testEmail\","
        + "\"emailPassword\":\"cipher\",\"carddavEnabled\":true}");
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codecInitializer.getCodec()).thenReturn(codec);
    when(codec.decode("cipher")).thenReturn("clear");
    when(featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)).thenReturn(true);
    when(emailConnectorService.getEmailConnector(1L)).thenReturn(emailConnector());
    UserEmailSetting posted = userEmailSetting();
    posted.setEmailConnectorId("+1");
    posted.setEmailPassword("");
    posted.setCarddavEnabled(null);
    Session session = mock(Session.class);
    try (MockedStatic<Session> mockedSession = mockStatic(Session.class)) {
      mockedSession.when(() -> Session.getInstance(any(Properties.class), any(Authenticator.class))).thenReturn(session);
      Store store = mock(Store.class);
      when(session.getStore()).thenReturn(store);

      userEmailSettingService.connectUserEmailSetting(posted, TEST_USER, false);

      ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
      verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
      UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
      assertEquals("1", persisted.getEmailConnectorId());
      assertEquals(Boolean.TRUE, persisted.getCarddavEnabled());
      verify(codec).encode("clear");
    }
  }

  @Test
  @SneakyThrows
  void aWriteWithoutAPasswordKeepsTheCiphertextStoredWithAnotherFormOfTheId() {
    SettingValue storedSetting = mock(SettingValue.class);
    when(settingService.get(any(Context.class), any(Scope.class), eq(UserEmailSettingService.USER_EMAIL_SETTING_KEY)))
                       .thenReturn(storedSetting);
    when(storedSetting.getValue()).thenReturn("{\"emailConnectorId\":\"001\",\"emailAddress\":\"testEmail\",\"emailPassword\":\"storedCipher\"}");
    UserEmailSetting model = userEmailSetting();
    model.setEmailPassword(null);
    model.setPasswordUnreadable(true);

    userEmailSettingService.setUserEmailSetting(model, TEST_USER, false);

    ArgumentCaptor<SettingValue> written = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(Context.class), any(Scope.class), anyString(), written.capture());
    UserEmailSettingEntity persisted = JsonUtils.fromJsonString(written.getValue().getValue().toString(), UserEmailSettingEntity.class);
    assertEquals("storedCipher", persisted.getEmailPassword());
  }
}
