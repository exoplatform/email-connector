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

import java.lang.reflect.UndeclaredThrowableException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import jakarta.mail.Authenticator;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonProcessingException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.emailConnector.entity.UserEmailSettingEntity;
import org.exoplatform.emailConnector.event.ContactBookReleaseEvent;
import org.exoplatform.emailConnector.event.EmailAccountChangedEvent;
import org.exoplatform.emailConnector.event.EmailBoxCleanupEvent;
import org.exoplatform.emailConnector.event.EmailBoxSyncEvent;
import org.exoplatform.emailConnector.event.EmailNotificationPreferencesChangedEvent;
import org.exoplatform.emailConnector.exception.CredentialsProviderMissingException;
import org.exoplatform.emailConnector.exception.ManagedConnectionLockedException;
import org.exoplatform.emailConnector.model.ContactImportState;
import org.exoplatform.emailConnector.model.ContactPublishQueue;
import org.exoplatform.emailConnector.model.ContactSyncState;
import org.exoplatform.emailConnector.model.EmailConnector;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.plugin.EmailConnectorTranslationPlugin;
import org.exoplatform.emailConnector.provider.EmailCredentialsResolver;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.emailConnector.utils.EmailContactUtils;
import org.exoplatform.emailConnector.utils.EmailSecurityUtils;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsChannel;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsException;
import org.exoplatform.services.connector.credentials.ConnectorTargetRefusedException;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.UserStatus;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.TokenServiceInitializationException;

import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.util.JsonUtils;

/**
 * A Service to manage user email setting
 */
@Service
public class UserEmailSettingService {

  /** What a connection with no password is refused with, when no stored one applies. */
  public static final String        PASSWORD_REQUIRED                                  =
                                                                                       "emailConnector.userSetting.passwordRequired";

  public static final String        EMAIL_CONNECTOR_SCOPE_ID                           = "EMAIL_CONNECTOR_SCOPE";

  public static final Scope         EMAIL_CONNECTOR_SCOPE                              =
                                                          Scope.APPLICATION.id(EMAIL_CONNECTOR_SCOPE_ID);

  public static final String        USER_EMAIL_SETTING_KEY                             = "userEmailSetting";

  /**
   * The setting that marks a connection made by managed mode rather than by the user,
   * stored beside the user's email setting. Its presence is the whole
   * fact: the users it marks are listed by one query on the key. A change of the
   * designation disconnects them in the background; a marked user still on a
   * connector managed mode no longer designates for them is disconnected at their
   * next login.
   */
  public static final String        CONNECTED_BY_MANAGED_MODE_KEY                      = "connectedByManagedMode";

  /**
   * The setting that records a connection managed mode made for the user and refused
   * because of the user's own account: the designated connector and the address the
   * provider named, as {@code <connectorId>:<address>} (EXO-91017). Kept while the user
   * is not connected, removed by the next connection that succeeds.
   */
  public static final String        MANAGED_REFUSED_KEY                                = "managedRefused";

  /**
   * The preferences a user's own disconnection set aside (EXO-90824): the account they
   * were about, then the notification choice, the default view and the address-book
   * options, with no credential. A connector whose provider asks for nothing has no
   * other way to reconnect than a disconnection and a connection, so the next
   * connection completes itself from this setting and removes it. A disconnection by the
   * platform ({@link #deleteUserEmailSetting(String)}) removes it as well; it reaches only
   * the users still connected, so what a user's own disconnection set aside stays until
   * their next connection, whatever happens to the connector meanwhile.
   */
  public static final String        DISCONNECTED_PREFERENCES_KEY                       = "disconnectedEmailPreferences";

  /**
   * Where earlier versions kept the address-book sync state, in the user's own
   * context: that copy is never read, since the user can write it, only removed.
   * The state now lives under {@code CONTACT_SYNC_STATE_SCOPE}, in the global
   * context.
   */
  public static final String        CONTACT_SYNC_STATE_KEY                             = "emailContactSyncState";

  /**
   * The vCard file import's own key, apart from both other documents for the
   * same reason they are apart from each other: whoever rewrites a shared
   * document last wins, silently.
   */
  public static final String        CONTACT_IMPORT_STATE_KEY                           = "emailContactImportState";

  /**
   * The outbound publish queue's own key, a fourth separate document for the
   * same last-writer-wins reason — and separate from the sync state in
   * particular because the sync rewrites its state on every run while the
   * queue usually stays empty for months.
   */
  public static final String        CONTACT_PUBLISH_QUEUE_KEY                          = "emailContactPublishQueue";

  /**
   * Where the address-book sync state lives, one entry per username in the global
   * context, never the user's own. The state names the address the sync calls
   * with the user's credentials, and a user can write any key of their own
   * context through the generic settings REST, which checks the context but not
   * the scope. A scope of its own, not a context id: the settings cache keys a
   * global entry by scope and key only, so a context id would share cache entries
   * with every other global key of the scope.
   */
  private static final Scope        CONTACT_SYNC_STATE_SCOPE                           = Scope.APPLICATION.id("EMAIL_CONTACT_SYNC_STATE");

  private static final String       USER_NOT_ALLOWED_FOR_CONNECT_EMAIL_SETTING_MESSAGE =
                                                                                       "User %s is not allowed to connect email setting";

  private static final Log          LOG                                                =
                                        ExoLogger.getLogger(UserEmailSettingService.class);

  /** The users whose legacy sync-state copy this node already removed, so it is removed once. */
  private final Set<String>         legacyContactSyncStateRemoved = ConcurrentHashMap.newKeySet();

  /** Whose account each store was connected for; weak, so a closed store is forgotten with it. */
  private final Map<Store, ConnectedAccount> connectedAccounts = Collections.synchronizedMap(new WeakHashMap<>());

  @Autowired
  private SettingService            settingService;

  @Autowired
  private CodecInitializer          codecInitializer;

  @Autowired
  private TranslationService        translationService;

  @Autowired
  private ExoFeatureService         featureService;

  @Autowired
  private EmailConnectorService     emailConnectorService;

  @Autowired
  private ApplicationEventPublisher eventPublisher;

  @Autowired
  private EmailSignatureService     emailSignatureService;

  @Autowired
  private EmailManagedModeService   emailManagedModeService;

  @Autowired
  private OrganizationService       organizationService;

  // required = false, same reason as EmailBoxService's own guard: the resolver
  // needs ConnectorCredentialsService, a bean of another WAR, so it is undefined
  // in this addon's own Spring test contexts.
  @Autowired(required = false)
  private EmailCredentialsResolver  emailCredentialsResolver;

  /**
   * Connect user email setting.
   * <p>
   * The mail filters' approvals end with a connection of another account than the
   * stored one, or with none stored, whatever {@code broadcast} says. The same account
   * connected again keeps them, unless {@code broadcast} is true.
   *
   * @param userEmailSetting userEmailSetting to connect
   * @param username user connecting the user email setting
   * @param broadcast whether {@link EmailBoxCleanupEvent} is raised, for the cached
   *          mail, the received shares, the contacts and the mail filters' approvals
   *          of the previous mailbox
   * @throws IllegalAccessException if user is not allowed to connect email
   *           setting
   * @throws ManagedConnectionLockedException when managed mode governs the user
   * @throws IllegalArgumentException carrying {@link #PASSWORD_REQUIRED} when the
   *           password is blank and no stored password applies
   */
  @Transactional
  public void connectUserEmailSetting(UserEmailSetting userEmailSetting,
                                      String username,
                                      boolean broadcast) throws IllegalAccessException {
    // Credentials the user types are never the designated connector's way in: its
    // provider asks the user for nothing.
    emailManagedModeService.checkUserMayChangeConnection(username, null);
    if (!canConnect(Long.parseLong(userEmailSetting.getEmailConnectorId()), username)) {
      throw new IllegalAccessException(String.format(USER_NOT_ALLOWED_FOR_CONNECT_EMAIL_SETTING_MESSAGE, username));
    }
    keepStoredPasswordWhenLeftBlank(userEmailSetting, username);
    // A connection stores the connector's number in its canonical form, however it was
    // posted. Only a connection does: a write that is not one keeps the stored form, so
    // the disconnection of the users stored in another form still finds them.
    String canonicalConnectorId = EmailConnectorUtils.canonicalConnectorId(userEmailSetting.getEmailConnectorId());
    if (canonicalConnectorId != null) {
      userEmailSetting.setEmailConnectorId(canonicalConnectorId);
    }
    Store store = null;
    try {
      store = connectWithTypedCredentials(userEmailSetting,
                                          emailConnectorService.getEmailConnector(Long.parseLong(userEmailSetting.getEmailConnectorId())));
      // Read before the write, which replaces it.
      UserEmailSetting stored = getStoredUserEmailSetting(username);
      keepPreferences(userEmailSetting, preferencesToKeep(stored, username));
      setUserEmailSetting(userEmailSetting, username, broadcast);
      // With broadcast, the cleanup event tells the mail filters already.
      if (!broadcast && !isConnectedAccount(stored,
                                            Long.parseLong(userEmailSetting.getEmailConnectorId()),
                                            userEmailSetting.getEmailAddress())) {
        eventPublisher.publishEvent(new EmailAccountChangedEvent(username));
      }
      // A connection the user makes is their own choice, even on the connector managed
      // mode had attached them to.
      markConnectedByManagedMode(username, false);
      clearManagedRefusal(username);
      forgetDisconnectedPreferences(username);
      eventPublisher.publishEvent(new EmailBoxSyncEvent(username));
    } catch (Exception e) {
      LOG.error("Error when connecting store for user {}", username, e);
      throw new IllegalStateException(String.format("Error when connecting store for user %s", username));
    } finally {
      try {
        if (store != null && store.isConnected()) {
          store.close();
        }
      } catch (MessagingException messagingException) {
        LOG.warn("Error when closing store", messagingException);
      }
    }
  }

  /**
   * Connects a user to a connector whose provider asks them for nothing, and
   * records it.
   * <p>
   * The mailbox is still opened first - with <b>the service account's own
   * material</b>, which is what this connection will use for every later
   * synchronisation. Answering "connected" without trying would move the failure of
   * a misconfigured technical account to the first sync, where the user sees an
   * empty mailbox and nobody is told why.
   * <p>
   * The address recorded is the one the provider <i>names</i>
   * ({@code resolveTargetIdentity} through the resolver), never one the caller
   * supplied: the mailbox that is opened and the address that is stored must be the
   * same, or the connector would sync one account under another's name. No password
   * is stored, because there is none - the material is produced per request.
   * <p>
   * The account-cleanup broadcast - which empties the mailbox mirror and ends every
   * share the user accepted - is raised only when the connector or the address
   * differs from the stored one: connecting again the account already connected
   * keeps the user's mail and shares.
   * <p>
   * A user managed mode governs may connect the designated connector only. That
   * connect replaces whatever connection the user has on another connector, active or
   * not, as the login-time switch does, and is marked as made by managed mode.
   *
   * @param emailConnectorId the connector preset to connect to
   * @param username the eXo login connecting
   * @throws IllegalAccessException when the user may not connect this connector
   * @throws ManagedConnectionLockedException when managed mode governs the user and
   *           this is not the designated connector
   * @throws IllegalArgumentException when the provider expects the user to supply
   *           something, or names no mailbox
   * @throws IllegalStateException when the mailbox refuses the service account
   */
  @Transactional(rollbackFor = Exception.class)
  public void connectThroughProvider(long emailConnectorId, String username) throws IllegalAccessException {
    Long governing = emailManagedModeService.checkUserMayChangeConnection(username, emailConnectorId);
    connectThroughProvider(emailConnectorId, username, governing != null, governing != null);
  }

  /**
   * The one-click connect, also made by managed mode at login, recording who made
   * the connection: only a connection made by managed mode is marked; one the user
   * makes clears the mark, since it is their own choice from then on. The managed
   * enrolment's mailbox probe can take as long as the server's connect and read
   * timeouts, so with {@code byManagedMode} the stored setting is read again after
   * the probe and right before the write, and nothing is written when it names a
   * connector by then. That narrows the window to the read and the write, without closing it:
   * two writers of one user's setting on two threads still race there.
   *
   * @param emailConnectorId the connector preset to connect to
   * @param username the eXo login connecting
   * @param byManagedMode true when managed mode makes the connection at login: the
   *          stored setting is read again before the write, nothing is written
   *          when the user configured a mailbox meanwhile, and a recorded
   *          connection is marked as made by managed mode
   * @return true when the connection was recorded, false when it was given up
   * @throws IllegalAccessException when the user may not connect this connector
   * @throws IllegalArgumentException when the provider expects the user to supply
   *           something, or names no mailbox
   * @throws IllegalStateException when the mailbox refuses the service account
   * @throws CredentialsProviderMissingException when no provider of the connector's
   *           name is registered; nothing was asked of the mail server
   */
  @Transactional(rollbackFor = Exception.class)
  public boolean connectThroughProvider(long emailConnectorId,
                                        String username,
                                        boolean byManagedMode) throws IllegalAccessException {
    return connectThroughProvider(emailConnectorId, username, byManagedMode, false);
  }

  /**
   * Moves a user managed mode governs from the connector they are on to the
   * designated one, at login: the one-click connect, without the rule that a user
   * keeps the mailbox they have. The designated mailbox is opened before anything is
   * written, so a refusal leaves the previous connection as it was. The connector
   * changes, so the account-cleanup broadcast empties the previous mailbox's mirror and
   * ends the shares the user accepted, as any rebind does. The connection is marked as
   * made by managed mode.
   * <p>
   * No entitlement check is made on {@code username}: the caller establishes it, and
   * it is never a value a client supplied. The managed enrolment calls this at login,
   * with the login's own user.
   *
   * @param emailConnectorId the designated connector
   * @param username the eXo login to move, established by the caller
   * @return true when the connection was recorded, false when the stored setting
   *         already named that connector by the time of the write
   * @throws IllegalAccessException when the connector is unknown or deactivated, or
   *           the mail feature is off
   * @throws IllegalArgumentException when the provider expects the user to supply
   *           something, or names no mailbox
   * @throws IllegalStateException when the mailbox refuses the service account
   * @throws CredentialsProviderMissingException when no provider of the connector's
   *           name is registered; nothing was asked of the mail server
   */
  @Transactional(rollbackFor = Exception.class)
  public boolean switchThroughProvider(long emailConnectorId, String username) throws IllegalAccessException {
    return connectThroughProvider(emailConnectorId, username, true, true);
  }

  private boolean connectThroughProvider(long emailConnectorId,
                                         String username,
                                         boolean byManagedMode,
                                         boolean replacing) throws IllegalAccessException {
    if (!(replacing ? isConnectable(emailConnectorId) : canConnect(emailConnectorId, username))) {
      throw new IllegalAccessException(String.format(USER_NOT_ALLOWED_FOR_CONNECT_EMAIL_SETTING_MESSAGE, username));
    }
    EmailConnector emailConnector = emailConnectorService.getEmailConnector(emailConnectorId);
    String providerName = emailConnector == null ? null : emailConnector.getAuthProviderName();
    if (emailCredentialsResolver != null && emailCredentialsResolver.isProviderMissing(providerName)) {
      // Nothing to ask, and nothing recorded: the resolver has said it once for the
      // provider's name, and the next attempt after the provider appears connects.
      throw new CredentialsProviderMissingException(providerName);
    }
    Store store = null;
    String address = null;
    try {
      // This path exists for the connectors that ask nothing. One that does ask is
      // refused here rather than connected with no credentials at all.
      if (emailCredentialsResolver == null || emailCredentialsResolver.requiresUserAction(providerName)) {
        throw new IllegalArgumentException("The provider of this connector expects the user to supply credentials");
      }
      address = emailCredentialsResolver.targetAccount(emailConnectorId, providerName, username);
      if (StringUtils.isBlank(address)) {
        if (byManagedMode) {
          saveManagedRefusal(username, emailConnectorId, address);
        }
        throw new IllegalArgumentException("The provider of this connector names no mailbox for this user");
      }
      store = connectThroughProviderMaterial(emailConnector, username);
      String storedConnectorId = byManagedMode ? getStoredUserEmailSetting(username).getEmailConnectorId() : null;
      if (replacing ? EmailConnectorUtils.sameConnector(storedConnectorId, emailConnectorId) : StringUtils.isNotBlank(storedConnectorId)) {
        return false;
      }
      // Read before the write: the cleanup broadcast wipes the mirror and ends every
      // accepted share, which is right for a rebind and wrong for a repeat connect
      // of the account the user already has.
      UserEmailSetting stored = getUserEmailSetting(username);
      boolean accountChanged = !isConnectedAccount(stored, emailConnectorId, address);
      UserEmailSetting connected = new UserEmailSetting();
      connected.setEmailConnectorId(String.valueOf(emailConnectorId));
      connected.setEmailAddress(address);
      keepPreferences(connected, preferencesToKeep(stored, username));
      setUserEmailSetting(connected, username, accountChanged);
      markConnectedByManagedMode(username, byManagedMode);
      clearManagedRefusal(username);
      forgetDisconnectedPreferences(username);
      eventPublisher.publishEvent(new EmailBoxSyncEvent(username));
      return true;
    } catch (ConnectorCredentialsException | MessagingException e) {
      if (byManagedMode && e instanceof ConnectorTargetRefusedException) {
        // The remote authority refused the account the provider named for this user:
        // recorded, so their screens stop offering a connection that is refused again.
        // The setting commits in the kernel transaction of SettingService's own
        // @ExoTransactional write, which the rollback of this method's Spring
        // transaction does not undo.
        saveManagedRefusal(username, emailConnectorId, address);
      }
      // A refusal: the provider produced no material for this user, or the mail
      // server would not open the mailbox with it. Routine, not an incident -
      // the login-time enrolment meets it at every attempt for every unattached
      // managed user - so the stack goes to debug and the cause travels with the
      // exception, for the caller to say why. Anything else is not a refusal and
      // propagates as it is.
      LOG.debug("Error when connecting store for user {} through its provider", username, e);
      throw new IllegalStateException(String.format("Error when connecting store for user %s", username), e);
    } finally {
      try {
        if (store != null && store.isConnected()) {
          store.close();
        }
      } catch (MessagingException messagingException) {
        LOG.warn("Error when closing store", messagingException);
      }
    }
  }

  /**
   * The preferences a connection keeps: the stored setting's when the user is connected,
   * otherwise the ones their own disconnection set aside, otherwise none. A disconnection
   * by the platform ({@link #deleteUserEmailSetting(String)}: a connector's deletion, a
   * provider change, a managed-mode change, a user managed mode no longer governs) of a
   * connected user sets nothing aside, so the connection that follows starts with every
   * preference unset. What a user's own disconnection set aside is still kept by the
   * rules of {@code keepPreferences}: the address-book options only for the same connector
   * and address.
   *
   * @param stored the user's stored setting, an empty one when there is none
   * @param username the eXo login connecting
   * @return the setting to complete the connection from, never null
   */
  private UserEmailSetting preferencesToKeep(UserEmailSetting stored, String username) {
    if (stored.getEmailConnectorId() != null) {
      return stored;
    }
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, DISCONNECTED_PREFERENCES_KEY);
    if (value == null || value.getValue() == null) {
      return new UserEmailSetting();
    }
    return JsonUtils.fromJsonString(value.getValue().toString(), UserEmailSetting.class);
  }

  /**
   * Sets aside the preferences of the setting a user's own disconnection is about to
   * remove, with the account they are about and no credential, for the next connection to
   * complete itself from. Nothing is set aside for a user who has no setting.
   *
   * @param stored the user's stored setting, read before its removal
   * @param username the eXo login disconnecting
   */
  private void setAsideDisconnectedPreferences(UserEmailSettingEntity stored, String username) {
    if (stored == null || stored.getEmailConnectorId() == null) {
      return;
    }
    UserEmailSettingEntity preferences = new UserEmailSettingEntity();
    preferences.setEmailConnectorId(stored.getEmailConnectorId());
    preferences.setEmailAddress(stored.getEmailAddress());
    preferences.setNotifyAllCategories(stored.getNotifyAllCategories());
    preferences.setNotifyCategories(stored.getNotifyCategories());
    preferences.setDefaultCategoryView(stored.getDefaultCategoryView());
    preferences.setCarddavEnabled(stored.getCarddavEnabled());
    preferences.setCarddavAutoPublish(stored.getCarddavAutoPublish());
    settingService.set(Context.USER.id(username),
                       EMAIL_CONNECTOR_SCOPE,
                       DISCONNECTED_PREFERENCES_KEY,
                       SettingValue.create(JsonUtils.toJsonString(preferences)));
  }

  /**
   * Forgets the preferences a disconnection set aside: a connection that succeeded holds
   * them now, or a disconnection by the platform drops them.
   *
   * @param username the eXo login
   */
  private void forgetDisconnectedPreferences(String username) {
    settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, DISCONNECTED_PREFERENCES_KEY);
  }

  /**
   * Completes a connection about to be written with the preferences the stored setting
   * holds, since {@link #setUserEmailSetting} rewrites the whole document from the model
   * it is handed and a connection carries only the account. The new-mail notification
   * choice ({@code notifyAllCategories}, {@code notifyCategories}) and the default view
   * ({@code defaultCategoryView}) name the add-on's own categories, the same whatever the
   * account, so they are kept on every connection of a connected user, to another account
   * as well. The address-book options ({@code carddavEnabled}, {@code carddavAutoPublish})
   * are about that account's address book, so they are kept only when the connector and
   * the address are the stored ones; another account starts with them unset, as its
   * address book is opted into anew. A value the connection does state is never
   * overwritten.
   * <p>
   * The preferences come from the stored setting, or, for a user who is not connected,
   * from the ones their own disconnection set aside ({@code preferencesToKeep}).
   *
   * @param connecting the setting about to be written, completed in place
   * @param stored the preferences to keep and the account they are about, an empty
   *          setting when there are none: its preferences are all unset and it names no
   *          connector, so nothing is kept
   */
  private void keepPreferences(UserEmailSetting connecting, UserEmailSetting stored) {
    if (connecting.getNotifyAllCategories() == null) {
      connecting.setNotifyAllCategories(stored.getNotifyAllCategories());
    }
    if (connecting.getNotifyCategories() == null) {
      connecting.setNotifyCategories(stored.getNotifyCategories());
    }
    if (connecting.getDefaultCategoryView() == null) {
      connecting.setDefaultCategoryView(stored.getDefaultCategoryView());
    }
    if (EmailConnectorUtils.sameConnector(stored.getEmailConnectorId(), connecting.getEmailConnectorId())
        && StringUtils.equalsIgnoreCase(stored.getEmailAddress(), connecting.getEmailAddress())) {
      if (connecting.getCarddavEnabled() == null) {
        connecting.setCarddavEnabled(stored.getCarddavEnabled());
      }
      if (connecting.getCarddavAutoPublish() == null) {
        connecting.setCarddavAutoPublish(stored.getCarddavAutoPublish());
      }
    }
  }

  /**
   * Whether a stored setting already names this connector and this address, so
   * that connecting them again changes nothing the cleanup broadcast is for.
   * Addresses compare as {@link EmailSecurityUtils#comparableAddress} writes them:
   * without the case of their ASCII letters, every other character as written.
   *
   * @param stored the user's stored setting, blank when there is none
   * @param emailConnectorId the connector being connected
   * @param address the address the provider names
   * @return true when the stored setting is that connector and that address
   */
  private boolean isConnectedAccount(UserEmailSetting stored, long emailConnectorId, String address) {
    return stored != null
        && EmailConnectorUtils.sameConnector(stored.getEmailConnectorId(), emailConnectorId)
        && EmailSecurityUtils.comparableAddress(address).equals(EmailSecurityUtils.comparableAddress(stored.getEmailAddress()));
  }

  /**
   * Set user email setting.
   * <p>
   * The per-user sync period is deliberately NOT copied from the caller: it is a
   * client-controlled field with nothing in the platform to reject an out-of-range
   * value, and the period resolver of the time preferred a stored per-user value
   * over the administration-wide one — so a crafted request
   * to {@code PUT /user-email-setting} could otherwise schedule that user's mailbox
   * to sync every minute, multiplying their provider logins and undercutting
   * whatever floor an administrator set on the sync-settings drawer. No UI ever
   * sends this field; nothing today legitimately needs it set, so it is always
   * persisted as {@code null}, which reads as "use the administration-wide period".
   *
   * <p>
   * The connector id is stored as given: a read-modify-write writer, the sync's status
   * update first of all, hands back the form it read. The connect paths store the
   * canonical form.
   *
   * @param userEmailSetting userEmailSetting to set
   * @param username user setting the user email setting
   */
  public void setUserEmailSetting(UserEmailSetting userEmailSetting, String username, boolean broadcast) {
    String encodedPassword = encodePassword(userEmailSetting.getEmailPassword());
    if (encodedPassword == null && userEmailSetting.isPasswordUnreadable()) {
      // The model came from a read whose decode failed (a codec the instance cannot
      // initialise, a ciphertext written under another key) and is handed back by a
      // read-modify-write writer -- the sync's status update first of all. Writing
      // the null it carries would turn a transient or repairable failure into a
      // deleted credential that no restored codeckey.txt brings back, so the stored
      // ciphertext stays -- for the same account only. A model built by a caller
      // carries no such mark: a deliberate passwordless write clears the password.
      encodedPassword = storedEncodedPassword(username, userEmailSetting);
    }
    userEmailSetting.setEmailPassword(encodedPassword);
    UserEmailSettingEntity userEmailSettingEntity = new UserEmailSettingEntity(userEmailSetting.getEmailConnectorId(),
                                                                               userEmailSetting.getEmailAddress(),
                                                                               userEmailSetting.getEmailPassword(),
                                                                               null,
                                                                               userEmailSetting.getEmailSyncStatus(),
                                                                               userEmailSetting.getEmailSyncFailedAttemps(),
                                                                               userEmailSetting.getLastEmailSyncStartDate());
    userEmailSettingEntity.setNotifyAllCategories(userEmailSetting.getNotifyAllCategories());
    userEmailSettingEntity.setNotifyCategories(userEmailSetting.getNotifyCategories());
    userEmailSettingEntity.setDefaultCategoryView(userEmailSetting.getDefaultCategoryView());
    // Only the switch: the sync signs in with the mailbox's own credentials, so
    // there is no second secret to store.
    userEmailSettingEntity.setCarddavEnabled(userEmailSetting.getCarddavEnabled());
    // Carried across like every other field here: this method rewrites the whole
    // settings document from the model it was handed, so a field left out of the
    // copy is a field silently dropped on the next save of anything else.
    userEmailSettingEntity.setCarddavAutoPublish(userEmailSetting.getCarddavAutoPublish());
    settingService.set(Context.USER.id(username),
                       EMAIL_CONNECTOR_SCOPE,
                       USER_EMAIL_SETTING_KEY,
                       SettingValue.create(JsonUtils.toJsonString(userEmailSettingEntity)));
    if (broadcast) {
      eventPublisher.publishEvent(new EmailBoxCleanupEvent(username));
    }
  }

  /**
   * Update only the new-mail notification / default-view preferences of a user's email setting,
   * without reconnecting the mailbox. A no-op when the user has no connected mailbox.
   * <p>
   * The notification preference is also what the Application Center badge counts by
   * ({@code EmailBoxService#countUnreadEmails}: the badge counts the messages that would
   * have notified), so saving it raises {@link EmailNotificationPreferencesChangedEvent}
   * — a Spring event rather than a call, because {@code EmailBoxService} already depends
   * on this service and the reverse edge would be a bean cycle; the glue listener on the
   * mail side turns it into the unread-count broadcast the badge listens to. Raised only
   * when the notification half actually changed: the default-view toggle shares this
   * write and does not move the count, and an unchanged preference must not cost an
   * eviction, a frame and a re-fetch. "Changed" is what the badge would read
   * differently — the switch itself, or the SET of opted-in ids while the switch is
   * off — not the shape the client happened to post ({@link #sameCategories}).
   *
   * @param username the user whose preferences are updated
   * @param notifyAllCategories notify for every new email (null/true) or only for the selected
   *          categories (false)
   * @param notifyCategories the Inbox category ids to notify about when notifyAllCategories is false
   * @param defaultCategoryView the Inbox category the mailbox drawer opens positioned to — in practice the
   *          Important category's id when the user's "open on Important" toggle is on, null when it is off
   */
  public void updateEmailPreferences(String username,
                                     Boolean notifyAllCategories,
                                     List<Long> notifyCategories,
                                     Long defaultCategoryView) {
    UserEmailSetting userEmailSetting = getUserEmailSetting(username);
    if (StringUtils.isBlank(userEmailSetting.getEmailConnectorId())) {
      return;
    }
    // The switch is read the way the badge reads it — null and true are the same
    // "all" — so a first save of "all" over an unset switch is not a change either.
    boolean notificationPreferenceChanged =
                                          Boolean.FALSE.equals(userEmailSetting.getNotifyAllCategories()) != Boolean.FALSE.equals(notifyAllCategories)
        || (Boolean.FALSE.equals(notifyAllCategories)
            && !sameCategories(userEmailSetting.getNotifyCategories(), notifyCategories));
    userEmailSetting.setNotifyAllCategories(notifyAllCategories);
    userEmailSetting.setNotifyCategories(notifyCategories);
    userEmailSetting.setDefaultCategoryView(defaultCategoryView);
    setUserEmailSetting(userEmailSetting, username, false);
    if (notificationPreferenceChanged) {
      eventPublisher.publishEvent(new EmailNotificationPreferencesChangedEvent(username));
    }
  }

  /**
   * Whether two opted-in category selections mean the same thing to the badge and
   * the notification: the same ids, in any order, with an absent list and an empty
   * one being the same "none". The client posts a list, the store keeps one, and
   * neither is guaranteed to spell an unchanged selection the same way twice. A
   * null id inside either list is ignored rather than refused: the predicate that
   * reads the selection ({@code EmailBoxService#shouldNotifyForCategories}) has
   * always tolerated one, and a change detector must not fail a save the rule
   * would have accepted.
   *
   * @param stored the ids as stored, may be null
   * @param posted the ids as posted, may be null
   * @return true when the two select the same categories
   */
  private boolean sameCategories(List<Long> stored, List<Long> posted) {
    return categoryIdSet(stored).equals(categoryIdSet(posted));
  }

  /**
   * The ids of a selection as a set, null list and null ids left out.
   *
   * @param categoryIds the ids, may be null or hold nulls
   * @return the non-null ids, never null
   */
  private Set<Long> categoryIdSet(List<Long> categoryIds) {
    return categoryIds == null ? Set.of()
                               : categoryIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
  }

  /**
   * Turns the address-book sync on or off for one user.
   * <p>
   * There is nothing else to configure. The address book belongs to the same
   * provider as the mailbox and answers to the same account, so the sync signs in
   * with the mail credentials — no second password to enter, to store, or to
   * re-enter when the mail one changes.
   *
   * @param username the mailbox owner
   * @param enabled whether the address book should sync
   */
  public void updateAddressBookBinding(String username, Boolean enabled) {
    UserEmailSetting userEmailSetting = getUserEmailSetting(username);
    if (StringUtils.isBlank(userEmailSetting.getEmailConnectorId())) {
      return;
    }
    userEmailSetting.setCarddavEnabled(enabled);
    setUserEmailSetting(userEmailSetting, username, false);
    // Raised whichever way the switch moved: turning the book off releases its
    // contacts, and turning it on releases whatever an earlier binding left behind
    // before the first sync of the new one runs.
    eventPublisher.publishEvent(new ContactBookReleaseEvent(username));
  }

  /**
   * Turns the automatic address-book push on or off for one user: whether a
   * contact they author through the form is published to their address book by
   * itself, with no second click.
   * <p>
   * Deliberately NOT folded into {@link #updateAddressBookBinding}, though the
   * two switches sit side by side on the settings screen. That one raises
   * {@link ContactBookReleaseEvent}, which lets go of the contacts of a book
   * the user is no longer bound to — the right thing when the binding moves,
   * and a heavy, contact-rewriting no-op to fire because somebody toggled a
   * preference about future saves. One endpoint, one meaning.
   *
   * @param username the mailbox owner
   * @param autoPublish whether newly authored contacts should publish on their
   *          own; null reads as off, exactly as an absent field does
   */
  public void updateAddressBookAutoPublish(String username, Boolean autoPublish) {
    UserEmailSetting userEmailSetting = getUserEmailSetting(username);
    if (StringUtils.isBlank(userEmailSetting.getEmailConnectorId())) {
      // Same guard as the other preference writers: with no connected mailbox
      // there is no settings document to write into, and creating one here
      // would store a preference about an account that does not exist.
      return;
    }
    userEmailSetting.setCarddavAutoPublish(autoPublish);
    setUserEmailSetting(userEmailSetting, username, false);
  }

  /**
   * Get user email setting by email connector id
   *
   * @param username user getting user email setting
   * @return stored {@link UserEmailSetting} in datasource
   */
  public UserEmailSetting getUserEmailSetting(String username) {
    UserEmailSetting userEmailSetting = getStoredUserEmailSetting(username);
    if (userEmailSetting.getEmailConnectorId() != null) {
      EmailConnector emailConnector =
                                    emailConnectorService.getEmailConnector(Long.parseLong(userEmailSetting.getEmailConnectorId()));
      if (emailConnector != null) {
        userEmailSetting.setCarddavAvailable(StringUtils.isNotBlank(emailConnector.getCarddavUrl()));
        userEmailSetting.setEmailConnectorImageUrl(emailConnector.getImageUrl());
        userEmailSetting.setEmailConnectorIcon(emailConnector.getIcon());
        userEmailSetting.setEmailConnectorName(emailConnector.getName());
        userEmailSetting.setEmailConnectorWebmailUrl(emailConnector.getWebmailUrl());
        userEmailSetting.setConnected(emailConnector.isActive());
      }
    }
    return userEmailSetting;
  }

  /**
   * The user's email setting as stored, password decoded, without the connector
   * fields {@link #getUserEmailSetting(String)} decorates it with.
   * <p>
   * This is the read the Personal credentials source runs once per mailbox
   * connection and once per send (EXO-89997): a {@link SettingService} read, served
   * by the platform's {@code CacheSettingServiceImpl} from the
   * {@code commons.SettingService} cache and updated by every {@code set} of the
   * same key - so a changed password is visible at once. The connector decoration
   * is a database read that credentials never need. Nothing may cache on top of
   * this read: it would be a second cache over one value, with its own invalidation
   * lifecycle.
   * <p>
   * A stored value that is not a mail setting reads as no configured mailbox, never
   * as a failure: the value is the user's own, and their settings context is also
   * writable through the platform's generic settings REST, around every check this
   * service makes on save (EXO-91325).
   *
   * @param username the eXo login
   * @return the stored setting, or an empty one when the user has no configured
   *         mailbox, or a stored value that does not read as one
   */
  public UserEmailSetting getStoredUserEmailSetting(String username) {
    SettingValue<?> userEmailSettingValue = settingService.get(Context.USER.id(username),
                                                               EMAIL_CONNECTOR_SCOPE,
                                                               USER_EMAIL_SETTING_KEY);
    UserEmailSetting storedUserEmailSetting = userEmailSettingValue == null ? null
                                                                            : parseStoredUserEmailSetting(userEmailSettingValue.getValue(),
                                                                                                          username);
    if (storedUserEmailSetting == null) {
      return new UserEmailSetting();
    }
    String storedPassword = storedUserEmailSetting.getEmailPassword();
    storedUserEmailSetting.setEmailPassword(decodePassword(storedPassword, username));
    storedUserEmailSetting.setPasswordUnreadable(StringUtils.isNotBlank(storedPassword)
        && storedUserEmailSetting.getEmailPassword() == null);
    storedUserEmailSetting.setPasswordStored(StringUtils.isNotBlank(storedUserEmailSetting.getEmailPassword()));
    return storedUserEmailSetting;
  }

  /**
   * The user's mail setting as their own screens read it: {@link #getUserEmailSetting(String)},
   * plus whether managed mode keeps them on the designated connector and which one.
   * Kept apart from the plain read, which the platform calls on every sync and every
   * write, so that only a screen pays for the managed-mode verdict.
   *
   * @param username the eXo login reading their setting
   * @return the setting, with {@code managed}, {@code managedConnectorId} and {@code refused} filled
   */
  public UserEmailSetting getUserEmailSettingWithManagedMode(String username) {
    UserEmailSetting userEmailSetting = getUserEmailSetting(username);
    Long managedConnectorId = emailManagedModeService.designatedConnectorFor(username);
    userEmailSetting.setManaged(managedConnectorId != null);
    userEmailSetting.setManagedConnectorId(managedConnectorId);
    userEmailSetting.setRefused(managedConnectorId != null && isManagedRefused(username, managedConnectorId));
    return userEmailSetting;
  }

  /**
   * Whether a connection managed mode made for this user on the designated connector was
   * refused because of their own account, and still would be (EXO-91017): the refusal
   * recorded names this connector, and the provider names the same address for them now
   * - none, when it named none. Addresses compare without case, as mail servers treat
   * them. Another designation, or another address resolved for the user, is worth a new
   * attempt, so the connection is offered again.
   * <p>
   * Never throws: a connector gone, a record that cannot be read or a provider that
   * cannot answer reads as no refusal, and the connection stays offered.
   *
   * @param username the eXo login
   * @param connectorId the connector managed mode designates for the user
   * @return true when the user's screens offer no connection and say why instead
   */
  public boolean isManagedRefused(String username, long connectorId) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, MANAGED_REFUSED_KEY);
    String stored = value == null || value.getValue() == null ? null : value.getValue().toString();
    int separator = stored == null ? -1 : stored.indexOf(':');
    if (separator <= 0 || !String.valueOf(connectorId).equals(stored.substring(0, separator)) || emailCredentialsResolver == null) {
      return false;
    }
    try {
      EmailConnector emailConnector = emailConnectorService.getEmailConnector(connectorId);
      if (emailConnector == null) {
        return false;
      }
      String address = emailCredentialsResolver.targetAccount(connectorId, emailConnector.getAuthProviderName(), username);
      return StringUtils.defaultString(StringUtils.trimToNull(address)).equalsIgnoreCase(stored.substring(separator + 1));
    } catch (ConnectorCredentialsException | RuntimeException e) {
      LOG.debug("The managed mail refusal of {} could not be checked; the connection stays offered", username, e);
      return false;
    }
  }

  /**
   * Forgets the managed refusals recorded on a connector whose mail server settings an
   * administrator just changed - its provider, a value of its provider configuration, a
   * secret typed again, its IMAP or SMTP host or port, or its SMTP security type
   * (EXO-91017, EXO-92306). The refusal was the answer
   * of the authentication now replaced: the users it names are offered the connection
   * again instead of waiting for their next login to retry it. A refusal recorded on
   * another connector, or one that cannot be read, is left alone.
   *
   * @param connectorId the connector whose authentication changed
   */
  public void forgetManagedRefusalsOn(long connectorId) {
    String prefix = connectorId + ":";
    int forgotten = 0;
    for (Context context : settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                                    Scope.APPLICATION.getName(),
                                                                                    EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                                    MANAGED_REFUSED_KEY,
                                                                                    0,
                                                                                    Integer.MAX_VALUE)) {
      String username = context.getId();
      SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, MANAGED_REFUSED_KEY);
      if (value != null && value.getValue() != null && value.getValue().toString().startsWith(prefix)) {
        clearManagedRefusal(username);
        forgotten++;
      }
    }
    if (forgotten > 0) {
      LOG.info("Forgot {} managed mail refusal(s) on connector {}: its authentication changed", forgotten, connectorId);
    }
  }

  /**
   * Disconnects the user's mailbox at their own request.
   * <p>
   * A user managed mode governs cannot: the instance keeps them on the designated
   * connector. The platform's own disconnections - a managed-mode change, a connector's
   * deletion - call {@link #deleteUserEmailSetting(String)} instead.
   * <p>
   * The user's notification choice, default view and address-book options are set aside
   * under {@link #DISCONNECTED_PREFERENCES_KEY}, for their next connection to keep: on a
   * connector whose provider asks for nothing, disconnecting and connecting again is the
   * only way to reconnect. A disconnection with no setting to read - nothing connected,
   * or a stored document that cannot be parsed - removes what is stored and leaves what an
   * earlier disconnection set aside in place.
   *
   * <p>
   * Runs in its own transaction, as {@link #deleteUserEmailSetting(String)} does: the
   * {@code BEFORE_COMMIT} account-cleanup listeners run in it; the AI filter cleanup
   * ({@code EmailFilterAiCleanupListener}, {@code AFTER_COMPLETION}) runs once it has
   * ended, committed or rolled back.
   * The setting removals and the set-aside commit
   * on their own, in the kernel transaction of SettingService's own
   * {@code @ExoTransactional} writes, which a rollback of this transaction does not undo.
   *
   * @param username the eXo login disconnecting
   * @throws ManagedConnectionLockedException when managed mode governs the user
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
  public void disconnectUserEmailSetting(String username) throws ManagedConnectionLockedException {
    emailManagedModeService.checkUserMayChangeConnection(username, null);
    UserEmailSettingEntity stored = settingToSetAside(username);
    removeUserEmailSetting(username);
    setAsideDisconnectedPreferences(stored, username);
  }

  /**
   * The stored setting as written, with no password decode: setting aside carries no
   * credential.
   *
   * @param username the eXo login disconnecting
   * @return the stored document, an empty one when there is none or it cannot be parsed
   */
  private UserEmailSettingEntity settingToSetAside(String username) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
    if (value == null || value.getValue() == null) {
      return new UserEmailSettingEntity();
    }
    try {
      return JsonUtils.fromJsonString(value.getValue().toString(), UserEmailSettingEntity.class);
    } catch (Exception e) {
      // Exception, not RuntimeException: a malformed document surfaces as Jackson's
      // checked exception, thrown sneakily. The disconnection still removes it.
      LOG.warn("Cannot read the mail setting of user {}; disconnected with no preferences set aside", username, e);
      return new UserEmailSettingEntity();
    }
  }

  /**
   * Delete user email setting.
   *
   * @param username user deleting user email setting
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void deleteUserEmailSetting(String username) {
    removeUserEmailSetting(username);
    forgetDisconnectedPreferences(username);
  }

  private void removeUserEmailSetting(String username) {
    settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
    // The mailbox is disconnected from here on: the event is raised whether or not the
    // removals that follow succeed.
    try {
      settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONNECTED_BY_MANAGED_MODE_KEY);
      // The signature belongs to the mail account's composer, so disconnecting the
      // mailbox takes it along -- its stored document AND its uploaded image file,
      // which nothing else would ever clean up.
      emailSignatureService.deleteEmailSignature(username);
    } finally {
      eventPublisher.publishEvent(new EmailBoxCleanupEvent(username));
    }
  }

  /**
   * Get users by email connector id.
   *
   * @param emailConnectorId email connector id
   * @return list of users with emailConnectorId configured in their user email
   *         setting; a user whose document cannot be read is logged and left out
   */
  public List<String> getUserEmailSettingsByEmailConnectorId(long emailConnectorId) {
    List<Context> contexts =
                           settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                                  Scope.APPLICATION.getName(),
                                                                                  EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                                  EmailConnectorService.USER_EMAIL_SETTING_KEY,
                                                                                  0,
                                                                                  Integer.MAX_VALUE);
    String connectorId = String.valueOf(emailConnectorId);
    return contexts.stream().map(Context::getId).filter(user -> isStoredOn(user, connectorId)).toList();
  }

  /**
   * The users whose stored connector id is a number written in another form than
   * its canonical one ({@code "012"}, {@code "+12"}). While stored ids
   * were compared as text, such a user was left out of the disconnection of a
   * connector whose provider changed and of the cleanup of a deleted connector;
   * {@link EmailManagedDisconnectionService#disconnectUsersWithNonCanonicalConnectorId()}
   * disconnects them.
   *
   * @return the users to disconnect; a user whose document cannot be read is selected
   *         too, so that the run counts them as left connected while the read fails;
   *         a document that is not JSON carries no id to judge and is left out, or it
   *         would fail every run
   */
  public List<String> getUsersWithNonCanonicalConnectorId() {
    List<Context> contexts =
                           settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                                  Scope.APPLICATION.getName(),
                                                                                  EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                                  EmailConnectorService.USER_EMAIL_SETTING_KEY,
                                                                                  0,
                                                                                  Integer.MAX_VALUE);
    return contexts.stream().map(Context::getId).filter(this::hasNonCanonicalConnectorId).toList();
  }

  private boolean hasNonCanonicalConnectorId(String username) {
    try {
      String storedConnectorId = getStoredEmailConnectorId(username);
      String canonicalConnectorId = EmailConnectorUtils.canonicalConnectorId(storedConnectorId);
      return canonicalConnectorId != null && !canonicalConnectorId.equals(storedConnectorId);
    } catch (Exception e) {
      // Exception, not RuntimeException: a malformed document surfaces as Jackson's
      // checked exception, thrown sneakily. One unreadable user must not fail the walk.
      if (e instanceof JsonProcessingException) {
        LOG.warn("The mail setting of user {} is not JSON; no connector id to judge, left out of the users with a non-canonical connector id",
                 username,
                 e);
        return false;
      }
      LOG.warn("Cannot read the mail setting of user {}; selected with the users with a non-canonical connector id", username, e);
      return true;
    }
  }

  private boolean isStoredOn(String username, String connectorId) {
    try {
      return EmailConnectorUtils.sameConnector(getStoredEmailConnectorId(username), connectorId);
    } catch (Exception e) {
      // Exception, not RuntimeException: a malformed document surfaces as Jackson's
      // checked exception, thrown sneakily. One unreadable user must not fail the walk.
      LOG.warn("Cannot read the mail setting of user {}; left out of the users of connector {}", username, connectorId, e);
      return false;
    }
  }

  /**
   * The address a user connects with, as stored, without reading the connector or
   * decoding the credentials next to it -- a database read for mapping a server's
   * identifiers back to people.
   *
   * @param username the eXo login
   * @return the address as stored, or null when the user has no mail setting
   */
  public String getStoredEmailAddress(String username) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
    if (value == null || value.getValue() == null) {
      return null;
    }
    UserEmailSettingEntity stored = JsonUtils.fromJsonString(value.getValue().toString(), UserEmailSettingEntity.class);
    return stored == null ? null : StringUtils.trimToNull(stored.getEmailAddress());
  }

  /**
   * The connector a user's stored setting names, read from the document alone: no
   * password decode, no connector read. What a walk over every user needs, and
   * nothing more.
   *
   * @param username the eXo login
   * @return the connector id as stored, or null when the user has no mail setting
   */
  public String getStoredEmailConnectorId(String username) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
    if (value == null || value.getValue() == null) {
      return null;
    }
    UserEmailSettingEntity stored = JsonUtils.fromJsonString(value.getValue().toString(), UserEmailSettingEntity.class);
    return stored == null ? null : stored.getEmailConnectorId();
  }

  /**
   * The address of every connected mailbox, with its owner: who a mail sent from a
   * mailbox connected here comes from, when that address is not the one their platform
   * account carries (EXO-90891). One walk over the stored documents, read as stored --
   * no password decode, no connector read. An address two users connected names
   * neither: it is left out rather than guessed.
   *
   * @return the eXo login by mailbox address in its comparable form; a user whose document cannot
   *         be read is logged and left out
   */
  public Map<String, String> getConnectedMailboxOwners() {
    List<Context> contexts =
                           settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                                  Scope.APPLICATION.getName(),
                                                                                  EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                                  EmailConnectorService.USER_EMAIL_SETTING_KEY,
                                                                                  0,
                                                                                  Integer.MAX_VALUE);
    Map<String, String> owners = new HashMap<>();
    Set<String> shared = new HashSet<>();
    for (Context context : contexts) {
      String username = context.getId();
      String stored = getConnectedStoredEmailAddress(username);
      // Keyed as a sender is compared (EmailSecurityUtils#comparableAddress), so
      // only the case of ASCII letters may differ from the mailbox's address.
      String address = EmailContactUtils.normalizeAddress(stored) == null ? null : EmailSecurityUtils.comparableAddress(stored);
      if (address == null || shared.contains(address)) {
        continue;
      }
      String other = owners.putIfAbsent(address, username);
      if (other != null && !other.equals(username)) {
        owners.remove(address);
        shared.add(address);
      }
    }
    return owners;
  }

  /**
   * The mailbox address a user's stored setting names, read from the document alone.
   *
   * @param username the eXo login
   * @return the address as stored, or null when there is none or the document cannot be read
   */
  private String getConnectedStoredEmailAddress(String username) {
    try {
      SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
      if (value == null || value.getValue() == null) {
        return null;
      }
      UserEmailSettingEntity stored = JsonUtils.fromJsonString(value.getValue().toString(), UserEmailSettingEntity.class);
      return stored == null || stored.getEmailConnectorId() == null ? null : stored.getEmailAddress();
    } catch (Exception e) {
      // Exception, not RuntimeException: a malformed document surfaces as Jackson's
      // checked exception, thrown sneakily. One unreadable user must not fail the walk.
      LOG.warn("Cannot read the mail setting of user {}; left out of the connected mailboxes", username, e);
      return null;
    }
  }

  /**
   * The users whose mail connection managed mode made, by one query on
   * the {@link #CONNECTED_BY_MANAGED_MODE_KEY} setting - no user document is read.
   *
   * @return the eXo logins, empty when nobody was attached by managed mode
   */
  public List<String> getUsersConnectedByManagedMode() {
    return settingService.getContextsByTypeAndScopeAndSettingName(Context.USER.getName(),
                                                                  Scope.APPLICATION.getName(),
                                                                  EmailConnectorService.EMAIL_CONNECTOR_SCOPE_ID,
                                                                  CONNECTED_BY_MANAGED_MODE_KEY,
                                                                  0,
                                                                  Integer.MAX_VALUE)
                         .stream()
                         .map(Context::getId)
                         .toList();
  }

  /**
   * Whether this user's mail connection was made by managed mode.
   *
   * @param username the eXo login
   * @return true when managed mode made it and the user has not connected since
   */
  public boolean isConnectedByManagedMode(String username) {
    return settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONNECTED_BY_MANAGED_MODE_KEY) != null;
  }

  /**
   * Records that a connection managed mode made for this user was refused because of
   * their own account, replacing any previous record.
   *
   * @param username the eXo login
   * @param connectorId the designated connector
   * @param address the address the provider named, blank when none
   */
  private void saveManagedRefusal(String username, long connectorId, String address) {
    settingService.set(Context.USER.id(username),
                       EMAIL_CONNECTOR_SCOPE,
                       MANAGED_REFUSED_KEY,
                       SettingValue.create(connectorId + ":" + StringUtils.defaultString(StringUtils.trimToNull(address))));
  }

  /**
   * Forgets the refusal recorded for this user, if any: a connection that succeeded.
   *
   * @param username the eXo login
   */
  private void clearManagedRefusal(String username) {
    settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, MANAGED_REFUSED_KEY);
  }

  /**
   * Records, or clears, that managed mode made this user's connection.
   *
   * @param username the eXo login
   * @param byManagedMode true to mark the connection, false to clear the mark
   */
  private void markConnectedByManagedMode(String username, boolean byManagedMode) {
    if (byManagedMode) {
      settingService.set(Context.USER.id(username),
                         EMAIL_CONNECTOR_SCOPE,
                         CONNECTED_BY_MANAGED_MODE_KEY,
                         SettingValue.create(Boolean.TRUE.toString()));
    } else {
      settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONNECTED_BY_MANAGED_MODE_KEY);
    }
  }

  /**
   * Connect to user mail box, resolving both the connector preset and what
   * authenticates the session.
   *
   * @param emailConnectorId the connector preset the account is bound to
   * @param username the eXo login the session is authenticated for — the key the
   *          configured provider derives the account from, and not something
   *          {@link UserEmailSetting} carries
   * @return store user box connected store
   * @throws MessagingException when the mailbox cannot be reached, or the
   *           connector no longer exists -- deleted while a sync that had read
   *           the setting was still running
   * @throws ConnectorCredentialsException when the configured provider cannot
   *           produce credentials for this account
   */
  public Store connect(String emailConnectorId,
                       String username) throws MessagingException, ConnectorCredentialsException {
    EmailConnector emailConnector = emailConnectorService.getEmailConnector(Long.parseLong(emailConnectorId));
    if (emailConnector == null) {
      throw new MessagingException("No email connector " + emailConnectorId);
    }
    Store store = connectThroughProviderMaterial(emailConnector, username);
    if (store != null) {
      connectedAccounts.put(store, new ConnectedAccount(username, emailConnector.getId()));
    }
    return store;
  }

  /**
   * Opens the mailbox with the provider's material, and once more with fresh material
   * when the server refuses the first (EXO-89649): material can go stale between being
   * produced and being used - a BlueMind session kept by the provider and dropped by a
   * BlueMind restart - and one retry turns that into a transparent recovery. Only an
   * authentication refusal is retried, and only once: a network error proves nothing
   * about the material, and a loop on genuinely wrong credentials would hammer the
   * server and could lock the shared technical account out.
   *
   * @param emailConnector the connector preset, holding the provider name
   * @param username the eXo login the session is authenticated for
   * @return the connected store
   * @throws MessagingException when the mailbox cannot be opened, or refuses fresh material too
   * @throws ConnectorCredentialsException when the provider cannot produce material
   */
  private Store connectThroughProviderMaterial(EmailConnector emailConnector,
                                               String username) throws MessagingException, ConnectorCredentialsException {
    try {
      return connect(emailConnector, authenticatorFor(emailConnector, username));
    } catch (MessagingException e) {
      if (!EmailCredentialsResolver.isAuthenticationFailure(e)
          || !emailCredentialsResolver.retriesAfterRefusal(emailConnector.getAuthProviderName())) {
        throw e;
      }
      LOG.debug("The mail server refused the credentials of user {}; retrying once with fresh ones", username, e);
      emailCredentialsResolver.invalidate(emailConnector.getId(),
                                          emailConnector.getAuthProviderName(),
                                          username,
                                          ConnectorCredentialsChannel.IMAP);
      return connect(emailConnector, authenticatorFor(emailConnector, username));
    }
  }

  /**
   * Fills a blank password with the stored one when the setting names the account
   * already stored - same connector, same address.
   * <p>
   * The settings read never sends the password back (EXO-90610), so a user who
   * re-saves their connection without retyping it posts a blank one. For the same
   * account that means "unchanged"; for another address or another connector the
   * stored password belongs to a different mailbox and must never be tried against
   * this one, so a password is required.
   * <p>
   * The connection drawer applies the same rule before it enables Save
   * ({@code EmailConnectorUserSettingDrawer.vue}, {@code passwordKept}): a change
   * here is a change there.
   *
   * @param userEmailSetting the setting as posted, completed in place
   * @param username the user connecting
   * @throws IllegalArgumentException carrying {@link #PASSWORD_REQUIRED} when the
   *           password is blank and no stored password applies
   */
  private void keepStoredPasswordWhenLeftBlank(UserEmailSetting userEmailSetting, String username) {
    if (StringUtils.isNotBlank(userEmailSetting.getEmailPassword())) {
      return;
    }
    UserEmailSetting stored = getStoredUserEmailSetting(username);
    if (!stored.isPasswordStored()
        || !EmailConnectorUtils.sameConnector(stored.getEmailConnectorId(), userEmailSetting.getEmailConnectorId())
        || !StringUtils.equalsIgnoreCase(stored.getEmailAddress(), userEmailSetting.getEmailAddress())) {
      throw new IllegalArgumentException(PASSWORD_REQUIRED);
    }
    userEmailSetting.setEmailPassword(stored.getEmailPassword());
  }

  /**
   * The account a store was connected for by {@link #connect(String, String)}: the eXo
   * user and the connector preset. Asked by the code that is handed only a store and
   * must know whose mailbox it is -- the folder walk and the Trash and Archive finders,
   * which keep out the folders of the mailboxes shared with that user on that server
   * (EXO-90548). A store reached another way answers null, and that code says so
   * (it warns) rather than guessing. Held weakly: a store nobody holds any more is
   * forgotten with it.
   *
   * @param store a connected store; null answers null, as the map holds no null key
   * @return the account, or null for a store not connected through that method
   */
  public ConnectedAccount getConnectedAccount(Store store) {
    return connectedAccounts.get(store);
  }

  /**
   * Whose account a store is on.
   *
   * @param username the eXo user the store was connected for
   * @param connectorId the connector preset the account is bound to
   */
  public record ConnectedAccount(String username, Long connectorId) {
  }

  /**
   * Connects with the credentials held by a setting, without asking any provider.
   * <p>
   * The one path that must stay raw, and the same exception CalDAV's connect-drawer
   * probe is: this validates credentials the user has <b>just typed</b>, before
   * {@code setUserEmailSetting} has stored them. A provider asked here would read
   * the <i>stored</i> setting — the previous password, or nothing at all on a first
   * connection — so the check would pass or fail on something other than what the
   * user entered.
   *
   * @param userEmailSetting the setting carrying the typed credentials
   * @param emailConnector the connector preset holding the IMAP endpoint
   * @return store user box connected store
   * @throws MessagingException when the mailbox refuses those credentials
   */
  public Store connectWithTypedCredentials(UserEmailSetting userEmailSetting,
                                           EmailConnector emailConnector) throws MessagingException {
    return connect(emailConnector, new Authenticator() {
      @Override
      protected PasswordAuthentication getPasswordAuthentication() {
        return new PasswordAuthentication(userEmailSetting.getEmailAddress(), userEmailSetting.getEmailPassword());
      }
    });
  }

  /**
   * What authenticates a mailbox connection, from the provider the connector
   * preset is configured with.
   * <p>
   * Split out because the sync's prefetch resolves it once on its own thread and
   * hands it to workers that must not read the database — the same reason the
   * connector is pre-resolved there.
   *
   * @param emailConnector the connector preset, holding the provider name
   * @param username the eXo login the material is resolved for
   * @return the authenticator to hand to the IMAP session
   * @throws ConnectorCredentialsException when the configured provider cannot
   *           produce credentials for this account
   */
  public Authenticator authenticatorFor(EmailConnector emailConnector,
                                        String username) throws ConnectorCredentialsException {
    if (emailCredentialsResolver == null) {
      // Falling back on the stored password here would be the failure mode this
      // migration exists to remove: the connector would keep authenticating with
      // the user's own credentials whatever provider an administrator configured,
      // with no error and no trace.
      throw new IllegalStateException("The connector credentials contract is not available; no mailbox can be authenticated");
    }
    return emailCredentialsResolver.authenticator(emailConnector.getId(),
                                                  emailConnector.getAuthProviderName(),
                                                  username,
                                                  ConnectorCredentialsChannel.IMAP);
  }

  /**
   * Connect to the user's mail box against an already-resolved connector preset. Pure
   * IMAP — no database read happens here, which is what lets the sync's parallel
   * body-prefetch workers call it from bare threads (no request lifecycle, no
   * EntityManager) after the sync thread resolved the connector AND the authenticator
   * once for all of them.
   *
   * @param emailConnector the connector preset holding the IMAP endpoint
   * @param authenticator what authenticates the session, resolved by the caller —
   *          the signature is what keeps this method free of any lookup, where a
   *          comment used to be all that said so
   * @return store user box connected store
   */
  public Store connect(EmailConnector emailConnector, Authenticator authenticator) throws MessagingException {
    Properties props = new Properties();
    props.setProperty("mail.imaps.ssl.enable", "true");
    props.setProperty("mail.store.protocol", "imaps");
    // Host and port both in the props now: the no-args connect() below reads the
    // endpoint from here, where the four-argument form used to carry it.
    // Trimmed where used: a stored value may carry surrounding whitespace, and JavaMail
    // resolves the host and reads the port verbatim.
    props.setProperty("mail.imaps.host", StringUtils.trim(emailConnector.getImapUrl()));
    props.setProperty("mail.imaps.port", StringUtils.trim(emailConnector.getImapPort()));
    // Timeouts on the imaps store so a slow or stuck fetch can never hang the sync
    // forever — a hung sync stays IN_PROGRESS and blocks every subsequent one. The
    // property prefix must match the protocol (imaps), not imap, or it is ignored.
    props.setProperty("mail.imaps.connectiontimeout", "15000");
    props.setProperty("mail.imaps.timeout", "30000");
    props.setProperty("mail.imaps.writetimeout", "30000");
    // Read a message body in one go. The default fetch size is 16KB, so every message is
    // pulled in 16KB slices, each its own round-trip to the server -- an HTML newsletter of a
    // few hundred KB costs a dozen of them, and the sync spends most of its time waiting on
    // the network rather than on the mailbox.
    props.setProperty("mail.imaps.fetchsize", "1048576");
    // getInstance (not getDefaultInstance) so these props actually apply rather than
    // silently reusing the first-ever session's properties — and with the authenticator,
    // so that the no-args connect() below has its credentials supplied by a callback at
    // connection time rather than read from a stored password here.
    Session session = Session.getInstance(props, authenticator);
    Store store = session.getStore();
    store.connect();
    return store;
  }

  /**
   * Get user email connectors.
   *
   * @param locale used language to retrieve email connectors names
   * @param username user getting email connectors
   * @return list of stored {@link EmailConnector} in datasource
   */
  public List<EmailConnector> getUserEmailConnectors(Locale locale, String username) {
    List<EmailConnector> activeEmailConnectors = emailConnectorService.getActiveEmailConnectors();
    activeEmailConnectors = activeEmailConnectors.stream().map(emailConnector -> {
      String translatedName =
                            translationService.getTranslationLabelOrDefault(EmailConnectorTranslationPlugin.EMAIL_CONNECTOR_OBJECT_TYPE,
                                                                            emailConnector.getId(),
                                                                            "name",
                                                                            locale);
      emailConnector.setName(translatedName);
      emailConnector.setUserConnected(isEmailConnectorUserConnected(emailConnector.getId(), getUserEmailSetting(username)));
      emailConnector.setCanConnect(canConnect(emailConnector.getId(), username));
      return emailConnector;
    }).toList();
    return activeEmailConnectors;
  }

  public boolean canConnect(long emailConnectorId, String username) {
    UserEmailSetting userEmailSetting = getUserEmailSetting(username);
    if (!isConnectable(emailConnectorId)) {
      return false;
    }
    if (userEmailSetting.getEmailConnectorId() != null
        && emailConnectorService.getEmailConnector(Long.parseLong(userEmailSetting.getEmailConnectorId())) != null
        && emailConnectorService.getEmailConnector(Long.parseLong(userEmailSetting.getEmailConnectorId())).isActive()
        && !isEmailConnectorUserConnected(emailConnectorId, userEmailSetting)) {
      return false;
    }
    return true;
  }

  private boolean isConnectable(long emailConnectorId) {
    if (!featureService.isActiveFeature(EmailConnectorUtils.EMAIL_FEATURE)) {
      return false;
    }
    EmailConnector emailConnector = emailConnectorService.getEmailConnector(emailConnectorId);
    return emailConnector != null && emailConnector.isActive();
  }

  /**
   * Whether the user is connected to a connector: their stored id is the connector's
   * number in its canonical form. A number stored in another form ({@code "007"},
   * {@code "+7"}) is not a connection, as when stored ids were compared as text: such a
   * user stays refused, their sync and their connections included, until the upgrade
   * disconnects them ({@link EmailManagedDisconnectionService#disconnectUsersWithNonCanonicalConnectorId()}),
   * or their connector is deactivated or deleted.
   */
  private boolean isEmailConnectorUserConnected(long emailConnectorId, UserEmailSetting userEmailSetting) {
    return String.valueOf(emailConnectorId).equals(userEmailSetting.getEmailConnectorId());
  }

  /**
   * Where this user's address-book sync got to, or a blank state when it has never
   * run. Never null, so callers do not branch on absence.
   *
   * @param username the mailbox owner
   * @return the stored state, or a fresh empty one
   */
  public ContactSyncState getContactSyncState(String username) {
    SettingValue<?> value = settingService.get(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, username);
    if (value == null || value.getValue() == null) {
      return new ContactSyncState();
    }
    try {
      return JsonUtils.fromJsonString(value.getValue().toString(), ContactSyncState.class);
    } catch (Exception e) {
      // Unreadable state is not worth failing over: the sync treats it as never
      // having run, which costs one full pass and fixes itself.
      LOG.warn("The stored contact sync state of user {} could not be read, starting from scratch", username, e);
      return new ContactSyncState();
    }
  }

  /**
   * Stores where the address-book sync got to, and removes it again when its user
   * no longer exists: a run still going when its user was deleted writes after the
   * deletion's cleanup. Checked after the write, which catches more of those runs
   * than a check before it, but not all of them: the user lookup is cached until
   * the deletion's listeners have all returned. What it misses is cleared when a
   * user is created, so an account created after the run ended never inherits it.
   *
   * @param state the state to store
   * @param username the mailbox owner
   */
  public void setContactSyncState(ContactSyncState state, String username) {
    settingService.set(Context.GLOBAL,
                       CONTACT_SYNC_STATE_SCOPE,
                       username,
                       SettingValue.create(JsonUtils.toJsonString(state)));
    if (!userExists(username)) {
      settingService.remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, username);
      return;
    }
    if (!legacyContactSyncStateRemoved.contains(username)) {
      removeLegacyContactSyncState(username);
    }
  }

  /**
   * Forgets everything the address-book sync knew about this user, so the next run
   * discovers and reads the whole address book again. What "reset the address
   * book" means, and what disconnecting a mailbox implies.
   *
   * @param username the mailbox owner
   */
  public void clearContactSyncState(String username) {
    settingService.remove(Context.GLOBAL, CONTACT_SYNC_STATE_SCOPE, username);
    removeLegacyContactSyncState(username);
  }

  /**
   * Drops the copy earlier versions kept in the user's own context. It is never
   * read: the user could have written it.
   *
   * @param username the mailbox owner
   */
  private void removeLegacyContactSyncState(String username) {
    settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONTACT_SYNC_STATE_KEY);
    legacyContactSyncStateRemoved.add(username);
  }

  private boolean userExists(String username) {
    try {
      return organizationService.getUserHandler().findUserByName(username, UserStatus.ANY) != null;
    } catch (Exception e) {
      // Unknown is not gone: keeping the state costs a stale row at worst,
      // dropping it a full pass over the address book.
      LOG.warn("Could not check whether user {} still exists, keeping their contact sync state", username, e);
      return true;
    }
  }

  /**
   * The publishes still waiting to reach this user's address book. Never null
   * and never with a null list, so callers iterate without branching — and an
   * unreadable stored queue reads as empty rather than failing, which loses at
   * worst the reminders to publish, never the contacts themselves (they are
   * rows of the store, not of this document).
   *
   * @param username the mailbox owner
   * @return the stored queue, or a fresh empty one
   */
  public ContactPublishQueue getContactPublishQueue(String username) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONTACT_PUBLISH_QUEUE_KEY);
    if (value == null || value.getValue() == null) {
      return new ContactPublishQueue();
    }
    try {
      ContactPublishQueue queue = JsonUtils.fromJsonString(value.getValue().toString(), ContactPublishQueue.class);
      if (queue == null || queue.getEntries() == null) {
        return new ContactPublishQueue();
      }
      return queue;
    } catch (Exception e) {
      LOG.warn("The stored contact publish queue of user {} could not be read, starting from empty", username, e);
      return new ContactPublishQueue();
    }
  }

  /**
   * Stores the publishes still waiting to reach the address book.
   *
   * @param queue the queue to store
   * @param username the mailbox owner
   */
  public void setContactPublishQueue(ContactPublishQueue queue, String username) {
    settingService.set(Context.USER.id(username),
                       EMAIL_CONNECTOR_SCOPE,
                       CONTACT_PUBLISH_QUEUE_KEY,
                       SettingValue.create(JsonUtils.toJsonString(queue)));
  }

  /**
   * Drops the publish queue entirely — what unbinding the address book implies:
   * the entries named a book that no longer exists, while the contacts they
   * pointed at stay in the store, publishable to whatever book comes next.
   *
   * @param username the mailbox owner
   */
  public void clearContactPublishQueue(String username) {
    settingService.remove(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONTACT_PUBLISH_QUEUE_KEY);
  }

  /**
   * Where this user's last vCard file import got to. Never null, so callers do
   * not branch on absence — a state with a null status says no import ever ran.
   *
   * @param username the store owner
   * @return the stored state, or a fresh empty one
   */
  public ContactImportState getContactImportState(String username) {
    SettingValue<?> value = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, CONTACT_IMPORT_STATE_KEY);
    if (value == null || value.getValue() == null) {
      return new ContactImportState();
    }
    try {
      return JsonUtils.fromJsonString(value.getValue().toString(), ContactImportState.class);
    } catch (Exception e) {
      // An unreadable state is a report that is gone, nothing more: the next
      // import writes a fresh one.
      LOG.warn("The stored contact import state of user {} could not be read, starting from scratch", username, e);
      return new ContactImportState();
    }
  }

  /**
   * Stores where a vCard file import got to — written at start, along the run
   * for the poll to see progress, and at the end as the report.
   *
   * @param state the state to store
   * @param username the store owner
   */
  public void setContactImportState(ContactImportState state, String username) {
    settingService.set(Context.USER.id(username),
                       EMAIL_CONNECTOR_SCOPE,
                       CONTACT_IMPORT_STATE_KEY,
                       SettingValue.create(JsonUtils.toJsonString(state)));
  }

  /**
   * Decode a stored password. Every failure yields null rather than propagating:
   * this method feeds {@link #getUserEmailSetting(String)}, which the drawer, the
   * badge, the MCP tools and both sync services all read, so an exception here
   * takes the whole account down instead of one field.
   *
   * @param password the stored, encoded password -- may be blank
   * @param username the mailbox owner, named in the log line when the decode fails
   * @return the decoded password, or null if there was none or it could not be
   *         decoded
   */
  private String decodePassword(String password, String username) {
    // Nothing to decode is not an error. The mail password always exists, so this
    // never came up until a second, optional password arrived: every user who has
    // never bound an address book stores a null one, and handing that to the codec
    // failed the whole settings read.
    if (StringUtils.isBlank(password)) {
      return null;
    }
    try {
      return codecInitializer.getCodec().decode(password);
    } catch (TokenServiceInitializationException e) {
      LOG.warn("Error when decoding password", e);
      return null;
    } catch (UndeclaredThrowableException e) {
      // The same failure shape as the blank password above, one layer down.
      // JCASymmetricCodec wraps every GeneralSecurityException in this one, and the
      // one that actually occurs is a BadPaddingException: the ciphertext was
      // written under a different codec key than the instance now holds -- a
      // re-unpacked distribution, a lost codeckey.txt, a database restored into
      // another instance. Nothing can recover that password, so treat it as absent
      // and let the account present as needing reconnection; propagating instead
      // makes the settings read fail, and the settings read is what serves the very
      // form the user would reconnect from.
      LOG.warn("The stored password of the mail account of user {} cannot be decrypted with the current codec key ({}); "
          + "the account is reported as disconnected and the user has to reconnect it",
               username,
               e.getCause() == null ? e.toString() : e.getCause().toString());
      return null;
    }
  }

  /**
   * Encode a password for storage.
   *
   * @param password the clear password -- may be blank
   * @return the encoded password, or null if there was none or it could not be
   *         encoded
   */
  private String encodePassword(String password) {
    if (StringUtils.isBlank(password)) {
      return null;
    }
    try {
      return codecInitializer.getCodec().encode(password);
    } catch (TokenServiceInitializationException e) {
      LOG.warn("Error when encoding password", e);
      return null;
    }
  }

  /**
   * The password as it is stored, still encoded -- what {@link #setUserEmailSetting}
   * keeps when the model it is handed could not decode it -- provided the stored
   * document names the same account (connector and address) as the model: another
   * account's ciphertext is never carried over.
   *
   * @param username the mailbox owner
   * @param model the settings being written
   * @return the stored encoded password of that account, or null
   */
  private String storedEncodedPassword(String username, UserEmailSetting model) {
    SettingValue<?> stored = settingService.get(Context.USER.id(username), EMAIL_CONNECTOR_SCOPE, USER_EMAIL_SETTING_KEY);
    if (stored == null || stored.getValue() == null) {
      return null;
    }
    UserEmailSettingEntity entity = JsonUtils.fromJsonString(stored.getValue().toString(), UserEmailSettingEntity.class);
    if (entity == null || !EmailConnectorUtils.sameConnector(entity.getEmailConnectorId(), model.getEmailConnectorId())
        || !StringUtils.equalsIgnoreCase(entity.getEmailAddress(), model.getEmailAddress())) {
      return null;
    }
    return entity.getEmailPassword();
  }

  /**
   * The stored document, when it names a connector every reader can parse.
   * <p>
   * The parse failure is caught as {@code Exception}, not {@code RuntimeException}:
   * social's {@code JsonUtils} lets Jackson's checked exception out sneakily, past
   * any caller's {@code RuntimeException} guard. Its message is logged at DEBUG
   * only, since Jackson quotes the source, which may carry the encoded password.
   *
   * @param value the stored value
   * @param username the eXo login, for the log line
   * @return the parsed document, or null when it names no connector or does not read
   *         as a mail setting at all
   */
  private UserEmailSetting parseStoredUserEmailSetting(Object value, String username) {
    UserEmailSetting stored;
    try {
      stored = value == null ? null : JsonUtils.fromJsonString(value.toString(), UserEmailSetting.class);
    } catch (Exception e) {
      LOG.warn("The stored mail setting of user {} is unreadable ({}); read as no configured mailbox",
               username,
               e.getClass().getSimpleName());
      LOG.debug("The stored mail setting of user {} is unreadable", username, e);
      return null;
    }
    if (stored == null || stored.getEmailConnectorId() == null) {
      return null;
    }
    if (!isConnectorId(stored.getEmailConnectorId())) {
      LOG.warn("The stored mail setting of user {} names no connector id; read as no configured mailbox", username);
      return null;
    }
    return stored;
  }

  /**
   * Whether a stored connector id is one the readers' {@code Long.parseLong} accepts.
   *
   * @param value the stored connector id
   * @return true when it parses as a long
   */
  private static boolean isConnectorId(String value) {
    try {
      Long.parseLong(value);
      return true;
    } catch (NumberFormatException e) {
      return false;
    }
  }
}
