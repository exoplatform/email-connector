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
package org.exoplatform.emailConnector.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.mail.Store;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.event.DelegatedFoldersDroppedEvent;
import org.exoplatform.emailConnector.event.EmailDelegationEvent;
import org.exoplatform.emailConnector.event.EmailDelegationEventType;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.MailboxAclException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.exception.SendModeMissingException;
import org.exoplatform.emailConnector.exception.SendModeUnavailableException;
import org.exoplatform.emailConnector.model.AclScope;
import org.exoplatform.emailConnector.model.DelegationFolder;
import org.exoplatform.emailConnector.model.DelegationFolders;
import org.exoplatform.emailConnector.model.DelegationGrantee;
import org.exoplatform.emailConnector.model.DelegationOrigin;
import org.exoplatform.emailConnector.model.DelegationPreset;
import org.exoplatform.emailConnector.model.DelegationStatus;
import org.exoplatform.emailConnector.model.DiscoveredFolder;
import org.exoplatform.emailConnector.model.DraftMailbox;
import org.exoplatform.emailConnector.model.EmailConnector;
import org.exoplatform.emailConnector.model.EmailDelegation;
import org.exoplatform.emailConnector.model.EmailFolder;
import org.exoplatform.emailConnector.model.FolderAccess;
import org.exoplatform.emailConnector.model.FolderAccessChange;
import org.exoplatform.emailConnector.model.FolderAccessResult;
import org.exoplatform.emailConnector.model.FolderAccessUpdate;
import org.exoplatform.emailConnector.model.FolderMessageCounts;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.GrantGranularity;
import org.exoplatform.emailConnector.model.GrantedDelegations;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MailFolderView;
import org.exoplatform.emailConnector.model.MailboxAce;
import org.exoplatform.emailConnector.model.MailboxAclCapabilities;
import org.exoplatform.emailConnector.model.MailboxRights;
import org.exoplatform.emailConnector.model.OwnFolder;
import org.exoplatform.emailConnector.model.SendIdentity;
import org.exoplatform.emailConnector.model.SendMode;
import org.exoplatform.emailConnector.model.SharedMailbox;
import org.exoplatform.emailConnector.model.SharedMailboxEntry;
import org.exoplatform.emailConnector.model.SharedMailboxFolder;
import org.exoplatform.emailConnector.model.SharedMailboxSearchFolders;
import org.exoplatform.emailConnector.model.SharedMailboxSearchScope;
import org.exoplatform.emailConnector.model.UserEmailSetting;
import org.exoplatform.emailConnector.provider.EmailCredentialsResolver;
import org.exoplatform.emailConnector.service.acl.MailboxAclEngine;
import org.exoplatform.emailConnector.service.acl.MailboxAclEngineRegistry;
import org.exoplatform.emailConnector.service.acl.MailCredentialsRefusal;
import org.exoplatform.emailConnector.service.acl.MailboxAclSession;
import org.exoplatform.emailConnector.service.acl.HttpAuthorizationResolver;
import org.exoplatform.emailConnector.service.acl.StoreOpener;
import org.exoplatform.emailConnector.storage.EmailBoxStorage;
import org.exoplatform.emailConnector.storage.EmailDelegationStorage;
import org.exoplatform.emailConnector.storage.EmailFolderStorage;
import org.exoplatform.emailConnector.utils.EmailConnectorUtils;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsChannel;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.IdentityManager;

/**
 * Mailbox delegation: an owner shares their mailbox with another eXo user, the share
 * becomes an ACL on the mail server, the grantee subscribes and reads it with their own
 * session. This service owns the lifecycle -- invite, accept, decline, leave, revoke --
 * and the reading of shares that already exist on the server; the protocol is the
 * {@link MailboxAclEngine}'s, the rows the storage's.
 * <p>
 * <b>The security contract, as code.</b>
 * <ul>
 * <li><b>The mailbox is always the caller's own.</b> Every server operation runs on a
 * {@link MailboxAclSession} built from the caller's own connected setting -- the
 * engine opens the caller's own store or REST session through it, lazily, and nobody
 * else's ({@link #session}); the owner's mailbox identifier comes from the owner's
 * stored setting, never from a request.</li>
 * <li><b>The grantee is resolved server-side.</b> The request names an eXo username;
 * the identifier the ACL receives is read from that user's own connected setting on
 * the same connector preset ({@link #resolveGranteeIdentifier}). A user not connected
 * there cannot be granted to: eXo would have to trust a typed login.</li>
 * <li><b>Allowlist, then intersection.</b> A preset is expanded by the engine into its
 * server's vocabulary, capped by the engine's allowlist ({@link MailboxRights#GRANTABLE},
 * {@code lrswit}, plus {@code e} where mail leaves and never on Trash, on IMAP: never
 * {@code a x p k}) and by the owner's own MYRIGHTS,
 * which this service reads -- eXo never grants a right the owner does not hold. The
 * owner holding {@code a} is not a precondition: the server's answer to SETACL decides
 * (Stalwart grants an owner's SETACL without {@code a} in MYRIGHTS). The row records
 * what the engine says it wrote, in letters and in the server's own words
 * ({@code NATIVE_RIGHTS}).</li>
 * <li><b>No unattended identity switch.</b> The ACL is written at <i>invite</i>, on the
 * owner's own session and consented action; it is not written at accept, which would
 * mean running SETACL as the owner on the grantee's request thread with nobody at the
 * screen. The corollary is deliberate and visible on both sides: <b>declining does not
 * revoke</b> ({@link #decline}); only the owner (or an administrator) removes the ACL.</li>
 * <li><b>Rows are read with their viewer.</b> A grantee's operation loads
 * {@code (id, granteeId)}, an owner's {@code (id, ownerId)}; someone else's id is "not
 * found", so ids enumerate nothing.</li>
 * <li><b>The server is the backstop.</b> Whatever eXo gets wrong, the server enforces
 * the rights it holds; this service exists so that a refusal is a fixed code and never
 * a stack trace or the server's own text.</li>
 * </ul>
 * <p>
 * <b>What phase 0 settled, and how this class honours it</b> (delegation plan, section
 * 13, observed live on 2026-09-21/22). Capability is probed per session by attempting
 * the command, never by the CAPABILITY advertisement, and discovery never depends on
 * NAMESPACE being advertised -- both servers tested answered without advertising. The
 * owner does hold {@code a} on BlueMind; it is still read per session, not assumed.
 * Read state is <b>one</b> {@code \Seen} per message, shared by the owner and every
 * delegate on both servers -- eXo mirrors that bit by decision and synthesises no
 * per-delegate state; {@code s} means "seen changes are kept", for the mailbox.
 * "Accept" means two things: purely eXo-side on IMAP engines (Stalwart listed the
 * share immediately), a real server-side subscription on BlueMind (the share was
 * invisible until accepted) -- {@link #accept} calls the engine's subscribe hook when
 * its capabilities say so, before looking for the mailbox. BlueMind e-mails the owner
 * on every rights change itself: an owner-facing notification of an ACL change this
 * add-on might add would have to be gated on {@code capabilities.serverNotifiesOwner()}
 * being false -- none exists today. The notices of an answer (accepted, declined,
 * left) are not ACL changes and are never gated
 * ({@code EmailDelegationNotificationListener#notifyOwner}). What is still open is
 * named where it matters, in the engine.
 */
@Service
public class EmailDelegationService {

  /** How many shared mailboxes one grantee may have accepted at once. */
  public static final String      MAX_PER_USER_PROPERTY      = "exo.email.delegation.maxPerUser";

  /** The default of {@link #MAX_PER_USER_PROPERTY}. */
  public static final int         DEFAULT_MAX_PER_USER       = 5;

  /**
   * How many folders of one shared mailbox a delegate's discovery registers, INBOX aside
   * (EXO-90548, plan S1.4): the roles first, then by name. A mailbox with more reports the
   * rest as not shown. Read from this JVM property, 50 by default -- the custom folders'
   * own cap.
   */
  public static final String      MAX_FOLDERS_PROPERTY       = "exo.email.delegation.maxFolders";

  /** The default of {@link #MAX_FOLDERS_PROPERTY}. */
  public static final int         DEFAULT_MAX_FOLDERS        = 50;

  /**
   * How often a shared mailbox's folders are discovered again from the periodic pass: at
   * most once per quarter-hour per share (plan S1.4, S1.7).
   */
  static final long               DISCOVERY_INTERVAL_MS      = 15L * 60 * 1000;

  /** The mailbox every grant is written on in this phase. */
  static final String             OWNER_INBOX                = MailFolder.INBOX;

  /** RFC 4314's wildcard identifier; never a grantee eXo maps to a person. */
  static final String             ANYONE                     = "anyone";

  // Message codes the interface translates (IllegalArgumentException -> 400).
  public static final String      SELF_MESSAGE               = "emailConnector.delegation.self";

  public static final String      GRANTEE_UNKNOWN_MESSAGE    = "emailConnector.delegation.granteeUnknown";

  public static final String      GRANTEE_NOT_CONNECTED_MESSAGE = "emailConnector.delegation.granteeNotConnected";

  public static final String      PRESET_INVALID_MESSAGE     = "emailConnector.delegation.presetInvalid";

  public static final String      ALREADY_SHARED_MESSAGE     = "emailConnector.delegation.alreadyShared";

  public static final String      NOT_ACCEPTABLE_MESSAGE     = "emailConnector.delegation.notAcceptable";

  public static final String      NOT_CHANGEABLE_MESSAGE     = "emailConnector.delegation.notChangeable";

  public static final String      NOT_PENDING_MESSAGE        = "emailConnector.delegation.notPending";

  public static final String      NOT_ACCEPTED_MESSAGE       = "emailConnector.delegation.notAccepted";

  public static final String      TOO_MANY_MESSAGE           = "emailConnector.delegation.tooMany";

  public static final String      NOT_FOUND_MESSAGE          = "emailConnector.delegation.notFound";

  /** A per-folder change names no folder of the owner's own mailbox (EXO-90556). */
  public static final String      FOLDER_UNKNOWN_MESSAGE     = "emailConnector.delegation.folderUnknown";

  /** A per-folder change names INBOX -- the share itself -- or Drafts, never shared (EXO-90556). */
  public static final String      FOLDER_NOT_EDITABLE_MESSAGE = "emailConnector.delegation.folderNotEditable";

  /** A per-folder change without a folder or an access, or naming one twice (EXO-90556). */
  public static final String      FOLDER_ACCESS_INVALID_MESSAGE = "emailConnector.delegation.folderAccessInvalid";

  /** Per-folder access asked of a server that grants a whole mailbox at once (EXO-90556). */
  public static final String      PER_FOLDER_UNSUPPORTED_MESSAGE = "emailConnector.delegation.perFolderUnsupported";

  /** A share of the owner's whole mailbox, whose folders cannot be chosen one by one (EXO-90816). */
  public static final String      WHOLE_MAILBOX_MESSAGE      = "emailConnector.delegation.wholeMailbox";

  /** No accepted share of the caller's has the name an agent gave (EXO-90555). */
  public static final String      SHARED_MAILBOX_NOT_FOUND_MESSAGE = "emailConnector.delegation.sharedMailboxNotFound";
  private static final Log        LOG                        = ExoLogger.getLogger(EmailDelegationService.class);

  /** A send mode that is not NONE, ON_BEHALF or AS (EXO-90582). */
  public static final String      SEND_MODE_INVALID_MESSAGE  = "emailConnector.sendMode.invalid";

  /** A send mode the owner's connector does not declare (EXO-90582). */
  public static final String      SEND_MODE_UNSUPPORTED_MESSAGE = "emailConnector.sendMode.unsupported";

  /** Writing in another's name switched off by the administrator (EXO-90582). */
  public static final String      SEND_MODE_DISABLED_MESSAGE = "emailConnector.sendMode.disabled";

  @Autowired
  private UserEmailSettingService userEmailSettingService;

  @Autowired
  private EmailConnectorService   emailConnectorService;

  @Autowired
  private MailboxAclEngineRegistry aclEngineRegistry;

  @Autowired
  private EmailDelegationStorage  emailDelegationStorage;

  @Autowired
  private EmailFolderStorage      emailFolderStorage;

  // Read for the switcher's unread counts only (getSharedMailboxes): the storage of the
  // same add-on, and it depends on nothing of this service, so no cycle.
  @Autowired
  private EmailBoxStorage         emailBoxStorage;

  @Autowired(required = false)
  private IdentityManager         identityManager;

  @Autowired(required = false)
  private EmailCredentialsResolver emailCredentialsResolver;

  @Autowired
  private ApplicationEventPublisher eventPublisher;

  // ---------------------------------------------------------------------------------
  // The owner's side
  // ---------------------------------------------------------------------------------

  /**
   * Who has access to the caller's own mailbox: the server's ACL on their INBOX, read
   * live on their own session, each entry mapped to the eXo user connected on the same
   * preset with that identifier and to its delegation row when one exists. The server
   * is the truth: an identifier eXo never wrote appears (granted in the server's own
   * interface, or by an administrator) and gets an {@code AVAILABLE/SERVER} row when it
   * maps to a connected user, so the grantee's side offers it; a row whose identifier
   * the ACL no longer carries is moved to {@code REVOKED}. An identifier nobody eXo
   * knows holds is listed raw, with no row and no action.
   * <p>
   * Unsupported server: the answer says why and lists eXo's own rows only. On a server
   * that accepts writing in the owner's name, each live share eXo made also carries what
   * the consent to it says: the grantee's display name, and whether the owner keeps a
   * copy (EXO-90582).
   *
   * @param ownerUsername the caller
   * @return the overview
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws MailboxAclException when the mailbox cannot be reached or refuses GETACL
   */
  public GrantedDelegations getGrantedDelegations(String ownerUsername) throws IllegalAccessException {
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    List<EmailDelegation> rows = emailDelegationStorage.getGranted(ownerUsername);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      if (!capabilities.supported()) {
        return new GrantedDelegations(capabilities, ownerMailbox, rowsOnly(rows));
      }
      List<MailboxAce> acl = engine.listAcl(session, OWNER_INBOX);
      List<DelegationGrantee> grantees = merge(ownerUsername, ownerMailbox, connector, acl, rows);
      if (capabilities.grantGranularity() == GrantGranularity.FOLDER
          && grantees.stream().anyMatch(grantee -> isExtendableEntry(grantee, connector, ownerMailbox))) {
        // What an Extend would add to each share eXo wrote (EXO-90548): the owner's role
        // folders as her session names them now, one LIST for the whole list, and only
        // when some share could be extended at all.
        Set<FolderRole> ownerRoles = roleFoldersOf(engine, session).keySet();
        grantees = grantees.stream()
                           .map(grantee -> isExtendableEntry(grantee, connector, ownerMailbox)
                                                                              ? grantee.withExtendableRoles(missingRoles(grantee.delegation(), ownerRoles))
                                                                              : grantee)
                           .toList();
      }
      if (!capabilities.sendModes().isEmpty()) {
        // What the consent to writing in her name tells the owner (EXO-90582): who, and
        // whether she keeps a copy -- the switch read once for the whole list.
        boolean sentCopyEnabled = isSentCopyEnabled();
        grantees = grantees.stream().map(grantee -> withConsentContext(grantee, sentCopyEnabled)).toList();
      }
      return new GrantedDelegations(capabilities, ownerMailbox, grantees);
    }
  }

  /**
   * One grantee of the owner's list with what the consent to their writing in her name
   * says (EXO-90582): their display name, and whether a mail they write in her name will
   * be filed in her Sent. For a share in use whose Sent the grantee's discovery found,
   * that is exactly the promise the send path keeps ({@link #sentCopyOf}); before that --
   * a pending share, or one not discovered yet -- it is what the grant wrote: her Sent
   * shared with an Editor's access. Only for a live share eXo made: nothing else offers
   * the consent.
   *
   * @param grantee the entry
   * @param sentCopyEnabled whether an administrator left the owner's copy on
   * @return the entry, with its consent context when it may be offered one
   */
  private DelegationGrantee withConsentContext(DelegationGrantee grantee, boolean sentCopyEnabled) {
    EmailDelegation delegation = grantee.delegation();
    if (delegation == null || delegation.getId() == null || !isLive(delegation) || delegation.getOrigin() != DelegationOrigin.EXO) {
      return grantee;
    }
    boolean sentCopy = false;
    if (sentCopyEnabled) {
      List<EmailFolder> folders = delegation.getStatus() == DelegationStatus.ACCEPTED
          ? emailFolderStorage.getDelegatedFolders(delegation.getGranteeId(), delegation.getId())
          : List.of();
      boolean sentDiscovered = folders.stream()
                                      .anyMatch(folder -> MailFolderView.TYPE_DELEGATED.equals(folder.getType()) && !folder.isMissing()
                                          && folder.getRole() == FolderRole.SENT);
      sentCopy = sentDiscovered ? sentCopyOf(folders, delegation) : sentSharedAsEditor(delegation);
    }
    return grantee.withConsentContext(fullNameOf(delegation.getGranteeId(), grantee.identifier()), sentCopy);
  }

  /**
   * Whether the grant shares the owner's Sent with an Editor's access -- the letters that
   * let a delegate file a copy there: Sent among the roles granted (or the whole mailbox),
   * and the owner's exception on it, or the share's preset when none, reading Editor.
   *
   * @param delegation the share
   * @return true when the grant covers Sent as an Editor
   */
  private static boolean sentSharedAsEditor(EmailDelegation delegation) {
    if (!delegation.grantsWholeMailbox() && !delegation.grantedRoleSet().contains(FolderRole.SENT)) {
      return false;
    }
    FolderAccess exception = delegation.accessException(FolderRole.SENT);
    return exception == null ? delegation.getPreset() == DelegationPreset.EDITOR : exception == FolderAccess.EDITOR;
  }

  /**
   * An eXo user's display name, the fallback when it cannot be read.
   *
   * @param username the user, possibly null
   * @param fallback what to answer otherwise
   * @return the name
   */
  private String fullNameOf(String username, String fallback) {
    String name = StringUtils.defaultString(fallback);
    if (StringUtils.isBlank(username) || identityManager == null) {
      return name;
    }
    try {
      Identity identity = identityManager.getOrCreateUserIdentity(username);
      String fullName = identity == null || identity.getProfile() == null ? null : identity.getProfile().getFullName();
      return StringUtils.isBlank(fullName) ? name : fullName;
    } catch (RuntimeException e) {
      LOG.debug("The display name of {} could not be resolved", username, e);
      return name;
    }
  }

  /**
   * Shares the caller's mailbox with another eXo user: writes the ACL on the caller's
   * own INBOX, on the caller's own session, then records the invitation.
   * <p>
   * The grant happens HERE and not at accept -- see the class comment. The order is:
   * the grantee resolved from their own connected setting on the same preset; the
   * server probed; the owner's own MYRIGHTS read -- {@code a} is not required, the
   * server's answer to SETACL decides; the engine handed the preset and the owner's
   * rights, expanding the one and capping by the other in its server's own vocabulary
   * (letters on IMAP, a verb on BlueMind -- plan, section 3.4); then the row
   * ({@code PENDING/EXO}) recording what was written, reusing a declined, revoked,
   * gone or available row of the same key so the unique key holds and the history
   * stays on one row.
   * <p>
   * On a per-folder server the grant covers INBOX and, beside it, the owner's Sent,
   * Archive, Trash and Spam as the owner's own session names them, each with its role's
   * letters -- an Editor holds {@code e} where mail leaves, never on Trash (EXO-90548,
   * PO decisions Q-1, Q-2). INBOX is read back with GETACL: a server that accepted it
   * and does not name the grantee afterwards shared nothing and is said so. A folder
   * refused beside INBOX does not undo the share; the row records what was shared. On a
   * per-mailbox server the grant is one call that covers every folder. On a server that
   * keeps whole-mailbox entries beside per-folder ones (BlueMind, EXO-90816), a grantee
   * who already holds the whole mailbox has that entry replaced where it stands, in one
   * call, and the share is recorded as the whole mailbox.
   *
   * @param ownerUsername the caller
   * @param granteeUsername the eXo user to share with
   * @param preset READER or EDITOR
   * @return the row as created
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException with a message code when the grantee is the
   *           caller, unknown, not connected on the same preset, the preset is not
   *           grantable, or the share already stands
   * @throws MailboxAclException when the server does not support ACLs, nothing is left
   *           to grant, or SETACL is refused
   */
  public EmailDelegation invite(String ownerUsername, String granteeUsername, DelegationPreset preset) throws IllegalAccessException {
    return invite(ownerUsername, granteeUsername, preset, null);
  }

  /**
   * {@link #invite(String, String, DelegationPreset)} with the owner's per-folder choice
   * for the role folders, made before the share exists (EXO-90556, PO decision P-2): a
   * role folder set to {@link FolderAccess#NONE} is never shared, not shared and removed
   * a moment later, and one set to the other preset is granted with that preset's
   * letters for its role -- so Editor on Trash still never holds {@code e}. The choice is
   * recorded as exceptions to the preset. Only on a per-folder server: a server that
   * grants a whole mailbox at once is refused rather than shown a choice it would ignore.
   *
   * @param ownerUsername the caller
   * @param granteeUsername the eXo user to share with
   * @param preset READER or EDITOR
   * @param roleAccess the access per role folder, beside INBOX; null or empty for the
   *          preset everywhere
   * @return the row as created
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException with a message code as the other invite, and
   *           {@code folderAccessInvalid} for a role that is not one of Sent, Archive,
   *           Trash, Spam or an access missing, {@code perFolderUnsupported} on a
   *           per-mailbox server
   * @throws MailboxAclException as the other invite
   */
  public EmailDelegation invite(String ownerUsername,
                                String granteeUsername,
                                DelegationPreset preset,
                                Map<FolderRole, FolderAccess> roleAccess) throws IllegalAccessException {
    if (preset == null || !preset.isGrantable()) {
      throw new IllegalArgumentException(PRESET_INVALID_MESSAGE);
    }
    Map<FolderRole, FolderAccess> exceptions = EmailDelegation.withoutPreset(validRoleAccess(roleAccess), preset);
    if (StringUtils.isBlank(granteeUsername) || granteeUsername.equals(ownerUsername)) {
      throw new IllegalArgumentException(SELF_MESSAGE);
    }
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    String granteeIdentifier = resolveGranteeIdentifier(granteeUsername, connector.getId());

    EmailDelegation existing = emailDelegationStorage.getByKey(granteeUsername, connector.getId(), ownerMailbox);
    if (existing != null && (existing.getStatus() == DelegationStatus.PENDING || existing.getStatus() == DelegationStatus.ACCEPTED)) {
      throw new IllegalArgumentException(ALREADY_SHARED_MESSAGE);
    }

    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    MailboxAce written;
    String grantedRoles;
    Map<FolderRole, String> roleFolders = new EnumMap<>(FolderRole.class);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requireSupported(capabilities);
      MailboxRights ownerRights = engine.myRights(session, OWNER_INBOX);
      if (!ownerRights.canAdminister()) {
        // NOT a refusal: 'a' is a positive signal, never a precondition -- the same
        // lesson the capability probe learned, met a second time on the same rig.
        // BlueMind answers lrswipkxtea, so the owner holds 'a' there; Stalwart 0.11.8
        // answers rliteswkxp for the owner OF THAT VERY MAILBOX -- no 'a' at all --
        // and then accepts her SETACL perfectly well (verified: the phase-0 grant to
        // bob was made exactly that way). Refusing here told the owner of a mailbox
        // she could not share her own mailbox, on a server that was willing.
        // So: try the command. A server that really does refuse answers the SETACL,
        // and engine.grant turns that into the refusal the user reads.
        LOG.debug("{} holds no administer right on their own INBOX ({}); granting anyway, the server decides",
                  ownerUsername,
                  ownerRights.letters());
      }
      // A grantee who already holds the owner's whole mailbox, on a server that keeps
      // whole-mailbox entries beside per-folder ones (EXO-90816): the invitation replaces
      // that entry where it stands, as it replaces any entry -- a folder entry beside it
      // would only add to it.
      boolean replacesWholeMailbox = capabilities.mailboxScope() && holdsWholeMailbox(engine, session, granteeIdentifier);
      if (!exceptions.isEmpty() && (capabilities.grantGranularity() != GrantGranularity.FOLDER || replacesWholeMailbox)) {
        // Before anything is written: the owner asked for a folder to be left out, and
        // this server would share it anyway.
        throw new IllegalArgumentException(PER_FOLDER_UNSUPPORTED_MESSAGE);
      }
      MailboxAce grant = replacesWholeMailbox ? engine.grantWholeMailbox(session, granteeIdentifier, preset, ownerRights)
                                              : engine.grant(session, OWNER_INBOX, granteeIdentifier, preset, ownerRights);
      written = recorded(engine, session, granteeIdentifier, grant);
      // Beside INBOX, the owner's Sent, Archive, Trash and Spam (EXO-90548, PO decision
      // Q-2), each with its role's letters and the owner's choice for it (EXO-90556);
      // one call on a per-mailbox server, and for a whole-mailbox entry.
      if (capabilities.grantGranularity() == GrantGranularity.MAILBOX || replacesWholeMailbox) {
        grantedRoles = EmailDelegation.GRANTED_WHOLE_MAILBOX;
      } else {
        roleFolders = roleFoldersOf(engine, session);
        grantedRoles = EmailDelegation.grantedRolesOf(grantRoleFolders(engine,
                                                                       session,
                                                                       granteeIdentifier,
                                                                       preset,
                                                                       exceptions,
                                                                       FolderRole.GRANTED,
                                                                       roleFolders));
      }
    }
    MailboxRights granted = written.rights() == null ? MailboxRights.NONE : written.rights();

    Date now = new Date();
    EmailDelegation delegation = existing == null ? new EmailDelegation() : existing;
    delegation.setGrantedRoles(grantedRoles);
    delegation.setOwnerRoleFolders(roleFolders);
    delegation.setFolderAccess(exceptions);
    delegation.setGranteeId(granteeUsername);
    delegation.setOwnerId(ownerUsername);
    delegation.setOwnerMailbox(ownerMailbox);
    delegation.setGranteeMailbox(granteeIdentifier);
    delegation.setConnectorId(connector.getId());
    // What was granted, not what was asked -- an Editor capped to lrs by the owner's
    // own rights is recorded a Reader; letters no preset reads as keep the choice.
    delegation.setPreset(written.preset() == null || written.preset() == DelegationPreset.CUSTOM ? preset : written.preset());
    delegation.setRights(granted.letters());
    delegation.setNativeRights(written.nativeRights());
    delegation.setStatus(DelegationStatus.PENDING);
    delegation.setOrigin(DelegationOrigin.EXO);
    delegation.setInvitedDate(now);
    delegation.setRespondedDate(null);
    delegation.setRevokedDate(null);
    delegation.setLastRightsCheckDate(now);
    delegation = existing == null ? emailDelegationStorage.create(delegation) : emailDelegationStorage.update(delegation);
    if (existing != null) {
      // A re-grant of a row the grantee may still have registered: their folders follow
      // at the next pass.
      markDiscoveryDue(delegation.getId());
    }
    LOG.info("Mailbox delegation granted: actor={} ownerMailbox={} grantee={} identifier={} rights={} folders={}",
             ownerUsername,
             ownerMailbox,
             granteeUsername,
             granteeIdentifier,
             granted.letters(),
             grantedRoles);
    publish(EmailDelegationEventType.INVITED, ownerUsername, delegation);
    return delegation;
  }

  /**
   * Removes a grantee's access: DELETEACL on the caller's own INBOX, on the caller's
   * own session, for the identifier the grant was written to (kept on the row, so this
   * works after the grantee disconnected their own mailbox from eXo) -- then on every
   * other folder of the caller whose ACL names that identifier, including an entry made
   * in another mail application, and on the folders the grant recorded (EXO-90548). The
   * row goes {@code REVOKED} and the grantee's registered folders of this mailbox are
   * dropped, the mail mirrored under them with them ({@link #dropDelegatedFolders}). On a
   * server that keeps whole-mailbox entries beside per-folder ones, the grantee's
   * whole-mailbox entry goes first (EXO-90816). The
   * owner's consent to the grantee writing in her name goes with the share (EXO-90582):
   * inviting them again starts with none.
   * <p>
   * No transaction spans the drop and the status write. A status write that fails after
   * the drop leaves the row saying the share is in use while its folders are gone: nothing
   * of the mailbox is served from them meanwhile, and the next revoke, leave or
   * reconciliation that finds the share ended writes the status again.
   *
   * @param ownerUsername the caller
   * @param id the delegation id
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code emailConnector.delegation.notChangeable} for a
   *           row of a mailbox the caller is no longer connected to
   * @throws MailboxAclException when the server refuses DELETEACL on INBOX, or
   *           {@code UNREACHABLE} when not every folder could be asked or freed: the row
   *           and the mirror stay as they are, for "Remove access" to be run again
   */
  public void revoke(String ownerUsername, long id) throws ObjectNotFoundException, IllegalAccessException {
    EmailDelegation delegation = asOwner(ownerUsername, id);
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    if (!connector.getId().equals(delegation.getConnectorId())
        || !mailboxIdentifier(ownerSetting).equalsIgnoreCase(delegation.getOwnerMailbox())) {
      // A row of a mailbox the owner is no longer connected to (EXO-90557): its DELETEACL
      // would remove the grantee's entry from the mailbox connected NOW, which this row
      // never covered.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    String identifier = StringUtils.isNotBlank(delegation.getGranteeMailbox()) ? delegation.getGranteeMailbox()
                                                                                : resolveGranteeIdentifierOrNull(delegation.getGranteeId(),
                                                                                                                 connector.getId());
    if (identifier == null && delegation.getStatus() != DelegationStatus.REVOKED) {
      // Nothing to remove on the server: a row that recorded no identifier whose grantee
      // has since disconnected. Writing REVOKED here would say the access is gone while
      // the server still grants it.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    if (identifier != null && delegation.getStatus() != DelegationStatus.REVOKED) {
      MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
      try (MailboxAclSession session = session(connector, ownerUsername, mailboxIdentifier(ownerSetting))) {
        MailboxAclCapabilities capabilities = engine.probe(session);
        requireSupported(capabilities);
        if (capabilities.mailboxScope()) {
          // The widest access first (EXO-90816): no folder write reaches a whole-mailbox
          // entry, and while it stands every folder stays readable.
          engine.revokeWholeMailbox(session, identifier);
        }
        engine.revoke(session, OWNER_INBOX, identifier);
        revokeOtherFolders(engine, session, identifier, delegation);
      }
    }
    // The folders first: a drop that fails leaves the share as it stands, to be revoked
    // again, rather than a REVOKED row whose mirror is still registered and served.
    dropDelegatedFolders(delegation.getGranteeId(), delegation.getId());
    delegation = writeEnded(delegation, DelegationStatus.REVOKED);
    LOG.info("Mailbox delegation revoked: actor={} ownerMailbox={} grantee={} identifier={}",
             ownerUsername,
             delegation.getOwnerMailbox(),
             delegation.getGranteeId(),
             identifier);
    publish(EmailDelegationEventType.REVOKED, ownerUsername, delegation);
  }

  /**
   * Changes the access a grantee holds on the caller's own mailbox to another preset --
   * the owner's "Change access": Reader to Editor and back, or a share whose letters no
   * preset names (set in the mail server's own interface) normalised to one.
   * <p>
   * The same write as {@link #invite}, on the same session and through the same engine
   * call: {@link MailboxAclEngine#grant} REPLACES the identifier's entry (RFC 4314 SETACL
   * sets the rights, it does not add to them), expands the preset into the server's own
   * vocabulary and caps it by the owner's rights -- no letters are written here, which
   * keeps a per-mailbox engine (BlueMind, phase 1b) a matter of its own grant. What is
   * recorded is what the engine says it wrote, and only that: the status, the dates and
   * the grantee's toggles are left as they stand -- an accepted share stays accepted, a
   * pending invitation stays pending with its new rights, and a leave made while the
   * server was asked stays a leave. A share revoked or gone meanwhile is refused as
   * not changeable.
   * <p>
   * A share that stands on the owner's whole mailbox, on a server that keeps such entries
   * beside per-folder ones, is changed at that scope (EXO-90816): a write on INBOX alone
   * would only add to it, never narrow it.
   * <p>
   * The owner's other shared folders follow (EXO-90548), each with its role's letters.
   * When the change narrows the access (to Reader), a folder that refuses the narrower
   * letters has the grantee's entry removed instead; one that refuses that too keeps the
   * wider access, and the call ends with {@code NOT_NARROWED} after recording the rest,
   * so the owner is told rather than shown a Reader that is not one.
   * <p>
   * Owner only, and only the owner's own rows: the row is resolved with the caller as
   * owner, so a delegate -- or anybody else -- asking gets "no such delegation", which
   * does not even say the row exists. A share no longer on the server (revoked, gone)
   * has nothing to change. The grantee is not notified: nothing on this server tells
   * them either, and their mailbox's controls follow the stored rights at their next
   * reading of the share.
   *
   * @param ownerUsername the caller, the mailbox's owner
   * @param id the delegation id
   * @param preset READER or EDITOR
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code emailConnector.delegation.presetInvalid} for a
   *           preset that is not grantable, {@code emailConnector.delegation.notChangeable}
   *           for a share that is no longer on the server, before the write or after it
   * @throws MailboxAclException when the server refuses or cannot be asked
   */
  public EmailDelegation changePreset(String ownerUsername, long id, DelegationPreset preset) throws ObjectNotFoundException,
                                                                                                IllegalAccessException {
    if (preset == null || !preset.isGrantable()) {
      throw new IllegalArgumentException(PRESET_INVALID_MESSAGE);
    }
    EmailDelegation delegation = asOwner(ownerUsername, id);
    if (delegation.getStatus() == DelegationStatus.REVOKED || delegation.getStatus() == DelegationStatus.GONE) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    if (!connector.getId().equals(delegation.getConnectorId()) || !ownerMailbox.equalsIgnoreCase(delegation.getOwnerMailbox())) {
      // A row of a mailbox the owner is no longer connected to: writing it would grant
      // the grantee access to the mailbox the owner is connected to NOW, which this row
      // never covered.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    String identifier = StringUtils.isNotBlank(delegation.getGranteeMailbox()) ? delegation.getGranteeMailbox()
                                                                                : resolveGranteeIdentifier(delegation.getGranteeId(),
                                                                                                           connector.getId());
    boolean keptSeen = delegation.getMailboxRights().canKeepSeen();
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    MailboxAce written;
    Set<FolderRole> kept = delegation.grantedRoleSet();
    // A folder the owner gave its own access keeps it (EXO-90556, PO decision P-5): the
    // preset moves the folders that follow it, and the owner's other folders are never
    // touched from here.
    Map<FolderRole, FolderAccess> exceptions = new EnumMap<>(FolderRole.class);
    if (delegation.getFolderAccess() != null) {
      exceptions.putAll(delegation.getFolderAccess());
    }
    Set<FolderRole> following = EnumSet.noneOf(FolderRole.class);
    kept.stream().filter(role -> !exceptions.containsKey(role)).forEach(following::add);
    Set<FolderRole> notNarrowed = EnumSet.noneOf(FolderRole.class);
    Set<FolderRole> removed = EnumSet.noneOf(FolderRole.class);
    Set<String> ownerNames = null;
    Map<FolderRole, String> roleFolders = new EnumMap<>(FolderRole.class);
    if (delegation.getOwnerRoleFolders() != null) {
      roleFolders.putAll(delegation.getOwnerRoleFolders());
    }
    // Only the folders eXo's own grant covered and that follow the preset: a folder it
    // never shared keeps whatever was decided for it elsewhere.
    Map<FolderRole, String> recordedFolders = new EnumMap<>(FolderRole.class);
    roleFolders.forEach((role, folder) -> {
      if (following.contains(role)) {
        recordedFolders.put(role, folder);
      }
    });
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requireSupported(capabilities);
      MailboxRights inboxRights = engine.myRights(session, OWNER_INBOX);
      if (capabilities.mailboxScope() && (delegation.grantsWholeMailbox() || holdsWholeMailbox(engine, session, identifier))) {
        // The access stands on the whole mailbox (EXO-90816): changed there, or a
        // narrowing written on INBOX alone would leave the wider entry in place.
        written = engine.grantWholeMailbox(session, identifier, preset, inboxRights);
        if (!delegation.grantsWholeMailbox()) {
          // eXo's own entry on INBOX follows as well: the two add up.
          engine.grant(session, OWNER_INBOX, identifier, preset, inboxRights);
        }
      } else {
        written = engine.grant(session, OWNER_INBOX, identifier, preset, inboxRights);
      }
      if (!kept.isEmpty()) {
        // The owner's folders as they are named NOW: a Trash renamed since the grant
        // would otherwise be written at a name that no longer exists, every retry.
        roleFolders.putAll(roleFoldersOf(engine, session));
      }
      // The owner's other shared folders follow the new preset (EXO-90548): a Reader
      // left an Editor on Trash would be a share wider than the one the owner reads.
      Set<FolderRole> changed = grantRoleFolders(engine, session, identifier, preset, Map.of(), following, roleFolders);
      if (preset == DelegationPreset.READER) {
        // A folder that would not take the narrower access loses the access altogether
        // rather than keep the wider one; one that refuses both is said to the owner.
        for (FolderRole role : new ArrayList<>(following)) {
          if (changed.contains(role)) {
            continue;
          }
          if (revokeRoleFolder(engine, session, identifier, role, roleFolders)) {
            kept.remove(role);
            removed.add(role);
          } else {
            notNarrowed.add(role);
          }
        }
        notNarrowed.addAll(narrowFormerRoleFolders(engine, session, identifier, recordedFolders, roleFolders));
        if (!following.isEmpty()) {
          // The owner's names, so the delegate's copy of each folder is named for sure.
          ownerNames = ownerNamesOf(engine, session);
        }
      }
    }
    MailboxRights granted = written.rights() == null ? MailboxRights.NONE : written.rights();
    DelegationPreset recorded = written.preset() == null || written.preset() == DelegationPreset.CUSTOM ? preset : written.preset();
    // A share recorded per folder keeps its folder roles in step with what was written;
    // a whole-mailbox (or older) share has none, and they are left untouched.
    boolean perFolder = delegation.getGrantedRoles() != null && !delegation.grantsWholeMailbox();
    // Only what was written on the server, and not over a share that ended while the
    // server was asked: the row read above is as old as the SETACL round-trip, and a
    // whole-row write from it would undo a leave made meanwhile .
    delegation = perFolder ? emailDelegationStorage.updateGrantedRights(ownerUsername,
                                                                       id,
                                                                       recorded,
                                                                       granted.letters(),
                                                                       written.nativeRights(),
                                                                       identifier,
                                                                       new Date(),
                                                                       EmailDelegation.grantedRolesOf(kept),
                                                                       roleFolders)
                           : emailDelegationStorage.updateGrantedRights(ownerUsername,
                                                                       id,
                                                                       recorded,
                                                                       granted.letters(),
                                                                       written.nativeRights(),
                                                                       identifier,
                                                                       new Date());
    if (delegation == null) {
      // Revoked or gone meanwhile. The owner's next reconcile reads the server's ACL
      // and offers the share again if this grant landed after the revoke.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    Map<FolderRole, FolderAccess> remaining = EmailDelegation.withoutPreset(exceptions, recorded);
    if (perFolder && !remaining.equals(exceptions)) {
      // An exception that now says what the preset says follows the preset again.
      EmailDelegation normalised = emailDelegationStorage.updateFolderGrants(ownerUsername,
                                                                            id,
                                                                            delegation.getGrantedRoles(),
                                                                            delegation.getOwnerRoleFolders(),
                                                                            remaining);
      if (normalised == null) {
        throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
      }
      delegation = normalised;
    }
    if (preset == DelegationPreset.READER) {
      // What the grantee's screens read narrows now, not at their next discovery; a
      // folder whose access was removed instead leaves them now.
      for (FolderRole role : following) {
        if (removed.contains(role)) {
          dropDelegatedFolderTree(delegation, roleFolders.get(role), false, ownerNames);
        } else {
          narrowDelegatedFolder(delegation, roleFolders.get(role), DelegationPreset.READER.rights(), ownerNames);
        }
      }
    }
    // The grantee's folders follow at their next pass, not a quarter-hour later.
    markDiscoveryDue(id);
    LOG.info("Mailbox delegation changed: actor={} ownerMailbox={} grantee={} identifier={} rights={}",
             ownerUsername,
             delegation.getOwnerMailbox(),
             delegation.getGranteeId(),
             identifier,
             granted.letters());
    if (keptSeen != granted.canKeepSeen()) {
      // The grantee's badge may count this inbox only while s is held (EXO-90546).
      publish(EmailDelegationEventType.RIGHTS_CHANGED, ownerUsername, delegation);
    }
    if (!notNarrowed.isEmpty()) {
      // Said, not swallowed: the owner asked for less access than a folder still gives.
      throw new MailboxAclException(MailboxAclException.NOT_NARROWED, "roles " + notNarrowed);
    }
    return delegation;
  }

  /**
   * Shares with the grantee the owner's folders a share written before EXO-90548 left
   * out -- Sent, Archive, Trash and Spam, beside the INBOX it already covers -- with the
   * share's own preset: the owner's "Extend access". The share must still be on INBOX --
   * one the owner removed in another mail application is not revived
   * ({@code notChangeable}). INBOX is then granted again, to the preset's letters of
   * today (an Editor now holds {@code e} there), and read back ({@code NOT_RECORDED}
   * when the server does not record it). Owner only, on the owner's own
   * session, and only for a share eXo wrote: a share made in the mail server's own
   * interface is never rewritten by eXo. Nothing is widened silently: this is the owner's
   * explicit act, answered with the consent text of the drawer that asks it (plan,
   * section S1.3, PO decision Q-4).
   *
   * @param ownerUsername the caller, the mailbox's owner
   * @param id the delegation id
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code emailConnector.delegation.notChangeable} for a
   *           share that is neither accepted nor pending, is no longer on the server (by
   *           its row, or by the INBOX ACL), was not written by eXo, has no preset, is on
   *           another mailbox than the one connected, or is on a server that grants a whole
   *           mailbox at once; when the owner's mailbox has no default role folder left to
   *           add; and when the share was revoked or went while the server was being asked;
   *           {@code wholeMailbox} for a grantee who holds the owner's whole mailbox on the
   *           server (EXO-90816)
   * @throws MailboxAclException when the server cannot be asked, no longer holds the
   *           share on INBOX ({@code NOT_RECORDED}), or refused every folder there was
   *           to add ({@code SERVER_REFUSED})
   */
  public EmailDelegation extend(String ownerUsername, long id) throws ObjectNotFoundException, IllegalAccessException {
    EmailDelegation delegation = asOwner(ownerUsername, id);
    // Only a share in use or on offer (decision 3b): a declined or merely available
    // share is extended by inviting again, a revoked or gone one not at all.
    if (!isExtendable(delegation)) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    if (!connector.getId().equals(delegation.getConnectorId()) || !ownerMailbox.equalsIgnoreCase(delegation.getOwnerMailbox())) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    String identifier = StringUtils.isNotBlank(delegation.getGranteeMailbox()) ? delegation.getGranteeMailbox()
                                                                                : resolveGranteeIdentifier(delegation.getGranteeId(),
                                                                                                           connector.getId());
    Set<FolderRole> granted = delegation.grantedRoleSet();
    Map<FolderRole, String> roleFolders = new EnumMap<>(FolderRole.class);
    if (delegation.getOwnerRoleFolders() != null) {
      roleFolders.putAll(delegation.getOwnerRoleFolders());
    }
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    MailboxAce written;
    boolean keptSeen = delegation.getMailboxRights().canKeepSeen();
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requireSupported(capabilities);
      if (capabilities.grantGranularity() != GrantGranularity.FOLDER) {
        throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
      }
      // A grantee holding the whole mailbox on the server already sees every folder
      // (EXO-90816): nothing to add, and a folder entry would only add to it.
      requireFolderScoped(engine, session, capabilities, delegation, identifier);
      // What there is to add, read before anything is written: the default roles her
      // mailbox has and the share does not cover yet (EXO-90548). Nothing to add is a
      // refusal, not an INBOX rewritten for nothing.
      Map<FolderRole, String> current = roleFoldersOf(engine, session);
      roleFolders.putAll(current);
      List<FolderRole> missing = missingRoles(delegation, current.keySet());
      if (missing.isEmpty()) {
        throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
      }
      // Still on the server? A share the owner removed in another mail application is
      // not revived by "Extend access": eXo never rewrites what was decided there.
      requireOnInbox(engine, session, identifier);
      // INBOX first, to the preset's letters of today -- a phase-1 Editor held no e
      // there, and without it a delete from the shared INBOX leaves the original
      // behind (PO decision Q-1). Read back, as a grant is.
      written = recorded(engine,
                         session,
                         identifier,
                         engine.grant(session, OWNER_INBOX, identifier, delegation.getPreset(), engine.myRights(session, OWNER_INBOX)));
      Set<FolderRole> added = grantRoleFolders(engine,
                                               session,
                                               identifier,
                                               delegation.getPreset(),
                                               delegation.getFolderAccess(),
                                               EnumSet.copyOf(missing),
                                               roleFolders);
      if (missing.stream().noneMatch(added::contains)) {
        // The server refused every folder there was to add: said as the refusal it is,
        // never recorded or answered as a success.
        throw new MailboxAclException(MailboxAclException.SERVER_REFUSED, "roles " + missing);
      }
      granted.addAll(added);
    }
    MailboxRights inboxRights = written.rights() == null ? MailboxRights.NONE : written.rights();
    DelegationPreset recorded = written.preset() == null || written.preset() == DelegationPreset.CUSTOM ? delegation.getPreset()
                                                                                                        : written.preset();
    // What the grants wrote, and only that, as changePreset records it
    //: the row read above is as old as the ACL round-trips, and a whole-row write
    // from it would undo a leave or a revoke made meanwhile.
    delegation = emailDelegationStorage.updateGrantedRights(ownerUsername,
                                                           id,
                                                           recorded,
                                                           inboxRights.letters(),
                                                           written.nativeRights(),
                                                           identifier,
                                                           new Date(),
                                                           EmailDelegation.grantedRolesOf(granted),
                                                           roleFolders);
    if (delegation == null) {
      // Revoked or gone meanwhile: the owner's next reconcile reads the server's ACL.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    // The folders just shared show at the grantee's next pass, not a quarter-hour later
    // (live on Stalwart: an Extend left the delegate on the Inbox alone).
    markDiscoveryDue(id);
    if (keptSeen != inboxRights.canKeepSeen()) {
      publish(EmailDelegationEventType.RIGHTS_CHANGED, ownerUsername, delegation);
    }
    LOG.info("Mailbox delegation extended: actor={} ownerMailbox={} grantee={} identifier={} folders={}",
             ownerUsername,
             delegation.getOwnerMailbox(),
             delegation.getGranteeId(),
             identifier,
             delegation.getGrantedRoles());
    return delegation;
  }

  /**
   * Whether "Extend access" can act on a share at all (EXO-90548): one eXo wrote, in use
   * or on offer (decision 3b), with a preset eXo grants, and recorded per folder -- a
   * grant of a whole mailbox at once already covers every folder.
   *
   * @param delegation the share, or null
   * @return true when an Extend may be asked for it
   */
  private static boolean isExtendable(EmailDelegation delegation) {
    return delegation != null
        && (delegation.getStatus() == DelegationStatus.ACCEPTED || delegation.getStatus() == DelegationStatus.PENDING)
        && delegation.getOrigin() == DelegationOrigin.EXO && delegation.getPreset() != null && delegation.getPreset().isGrantable()
        && !delegation.grantsWholeMailbox();
  }

  /**
   * {@link #isExtendable} for the mailbox the owner is connected to now: extend refuses a
   * row of another connector or mailbox, so the list never offers it.
   *
   * @param delegation the share, or null
   * @param connector the owner's connector
   * @param ownerMailbox the owner's mailbox address
   * @return true when an Extend of it can succeed on this mailbox
   */
  private static boolean isExtendableHere(EmailDelegation delegation, EmailConnector connector, String ownerMailbox) {
    return isExtendable(delegation) && connector.getId().equals(delegation.getConnectorId())
        && ownerMailbox.equalsIgnoreCase(delegation.getOwnerMailbox());
  }

  /**
   * {@link #isExtendableHere} for one entry of the owner's list: never for an entry that
   * stands on the owner's whole mailbox (EXO-90816), which already covers every folder.
   *
   * @param grantee the entry
   * @param connector the owner's connector
   * @param ownerMailbox the owner's mailbox address
   * @return true when an Extend of it can succeed on this mailbox
   */
  private static boolean isExtendableEntry(DelegationGrantee grantee, EmailConnector connector, String ownerMailbox) {
    return grantee.scope() != AclScope.MAILBOX && isExtendableHere(grantee.delegation(), connector, ownerMailbox);
  }

  /**
   * The default roles (Sent, Archive, Trash, Spam -- never Drafts) the owner's mailbox has
   * and a share does not cover yet, in the order they are granted: exactly what an
   * Extend adds (EXO-90548).
   *
   * @param delegation the share
   * @param ownerRoles the roles the owner's mailbox has now
   * @return the roles to add, possibly empty
   */
  private static List<FolderRole> missingRoles(EmailDelegation delegation, Set<FolderRole> ownerRoles) {
    Set<FolderRole> granted = delegation.grantedRoleSet();
    // A folder the owner chose not to share is not missing (EXO-90556): Extend never
    // offers it again.
    return FolderRole.GRANTED.stream()
                             .filter(ownerRoles::contains)
                             .filter(role -> !granted.contains(role))
                             .filter(role -> delegation.accessException(role) != FolderAccess.NONE)
                             .toList();
  }

  /**
   * Refuses to act on a share the INBOX ACL no longer names: removed in another mail
   * application while its row still says otherwise. An ACL that cannot be read decides
   * nothing here; the grant's own read-back follows.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @throws IllegalArgumentException {@code notChangeable} when the ACL does not name them
   */
  private void requireOnInbox(MailboxAclEngine engine, MailboxAclSession session, String identifier) {
    List<MailboxAce> acl;
    try {
      acl = engine.listAcl(session, OWNER_INBOX);
    } catch (MailboxAclException e) {
      LOG.debug("The ACL could not be read before extending a share ({})", e.getCode());
      return;
    }
    boolean named = acl.stream().anyMatch(ace -> ace != null && identifier != null && identifier.equalsIgnoreCase(ace.identifier()));
    if (!named) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
  }

  /**
   * The entry the server holds for the grantee after a grant, read back with GETACL on
   * INBOX -- the letters recorded are the server's, not eXo's wish. A server that
   * accepted the SETACL and does not name the grantee afterwards shared nothing, and is
   * said so ({@code NOT_RECORDED}), whatever it answered; a server whose ACL cannot be
   * read back leaves the entry as written (EXO-90548).
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param written what the grant wrote
   * @return the entry as the server holds it
   * @throws MailboxAclException {@code NOT_RECORDED} when the ACL does not name the grantee
   */
  private MailboxAce recorded(MailboxAclEngine engine, MailboxAclSession session, String identifier, MailboxAce written) {
    List<MailboxAce> acl;
    try {
      acl = engine.listAcl(session, OWNER_INBOX);
    } catch (MailboxAclException e) {
      LOG.debug("The ACL could not be read back after a grant ({}); keeping what was written", e.getCode());
      return written;
    }
    for (MailboxAce ace : acl) {
      if (ace != null && identifier != null && identifier.equalsIgnoreCase(ace.identifier())) {
        return ace;
      }
    }
    throw new MailboxAclException(MailboxAclException.NOT_RECORDED, identifier);
  }

  /**
   * The owner's folders by role, from the owner's session. A server that cannot say is
   * no reason to fail the share INBOX already holds: none are shared beside it.
   *
   * @param engine the engine
   * @param session the owner's session
   * @return the folder name of each role found, never null
   */
  private Map<FolderRole, String> roleFoldersOf(MailboxAclEngine engine, MailboxAclSession session) {
    Map<FolderRole, String> roleFolders = new EnumMap<>(FolderRole.class);
    try {
      roleFolders.putAll(engine.findRoleFolders(session));
    } catch (MailboxAclException e) {
      LOG.info("The owner's folders could not be read ({}); only INBOX is shared", e.getCode());
    }
    return roleFolders;
  }

  /**
   * Grants a preset on the owner's folder of each role, with that role's letters, and
   * answers the roles the server accepted. One folder refused -- the server's NO, or
   * nothing left once capped by the owner's rights on it -- does not undo the others nor
   * INBOX: the row records what was actually shared, and the owner's list says what
   * could not be.
   *
   * A role the owner set apart (EXO-90556) is granted with its own access, and one set
   * to {@link FolderAccess#NONE} is not granted at all.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param preset READER or EDITOR
   * @param exceptions the owner's per-folder exceptions to the preset, possibly empty
   * @param roles the roles to grant
   * @param roleFolders the owner's folder of each role
   * @return the roles granted, never null
   */
  private Set<FolderRole> grantRoleFolders(MailboxAclEngine engine,
                                           MailboxAclSession session,
                                           String identifier,
                                           DelegationPreset preset,
                                           Map<FolderRole, FolderAccess> exceptions,
                                           Collection<FolderRole> roles,
                                           Map<FolderRole, String> roleFolders) {
    Set<FolderRole> granted = EnumSet.noneOf(FolderRole.class);
    for (FolderRole role : roles == null ? List.<FolderRole> of() : roles) {
      String folder = roleFolders == null ? null : roleFolders.get(role);
      FolderAccess exception = exceptions == null ? null : exceptions.get(role);
      if (StringUtils.isBlank(folder) || isInbox(folder) || role == FolderRole.DRAFTS || exception == FolderAccess.NONE) {
        continue;
      }
      DelegationPreset rolePreset = exception == null ? preset : exception.preset();
      try {
        engine.grant(session, folder, identifier, rolePreset, engine.myRights(session, folder), role);
        granted.add(role);
      } catch (MailboxAclException e) {
        LOG.info("The owner's {} folder could not be shared ({})", role, e.getCode());
      }
    }
    return granted;
  }

  /**
   * Narrowing's second pass: the folder a grant was recorded on, when a role now names
   * another folder -- the role moved (another folder became the Trash) rather than the
   * folder being renamed, which carries its ACL with it. That folder still holds eXo's
   * own wider grant: it is narrowed to Reader, else the grantee's entry removed. A
   * recorded folder whose ACL no longer names the grantee -- the rename case, or a folder
   * gone -- needs nothing; one whose ACL cannot be read is said not narrowed.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param recordedFolders the folders eXo's grant covered, by role, as recorded
   * @param currentFolders the role folders as the owner's session names them now
   * @return the roles whose former folder keeps the wider access, never null
   */
  private Set<FolderRole> narrowFormerRoleFolders(MailboxAclEngine engine,
                                                  MailboxAclSession session,
                                                  String identifier,
                                                  Map<FolderRole, String> recordedFolders,
                                                  Map<FolderRole, String> currentFolders) {
    Set<FolderRole> notNarrowed = EnumSet.noneOf(FolderRole.class);
    Map<FolderRole, String> moved = new EnumMap<>(FolderRole.class);
    recordedFolders.forEach((role, folder) -> {
      if (StringUtils.isNotBlank(folder) && !isInbox(folder) && !folder.equals(currentFolders.get(role))) {
        moved.put(role, folder);
      }
    });
    if (moved.isEmpty()) {
      return notNarrowed;
    }
    moved.forEach((role, folder) -> {
      boolean named;
      try {
        // That one folder, asked directly: exact, and never cut off by a folder cap.
        named = engine.listAcl(session, folder)
                      .stream()
                      .anyMatch(ace -> ace != null && identifier != null && identifier.equalsIgnoreCase(ace.identifier()));
      } catch (MailboxAclException e) {
        LOG.warn("The owner's former {} folder could not be checked while narrowing an access ({})", role, e.getCode());
        notNarrowed.add(role);
        return;
      }
      if (!named) {
        return;
      }
      try {
        engine.grant(session, folder, identifier, DelegationPreset.READER, engine.myRights(session, folder), role);
      } catch (MailboxAclException e) {
        if (!revokeRoleFolder(engine, session, identifier, role, Map.of(role, folder))) {
          notNarrowed.add(role);
        }
      }
    });
    return notNarrowed;
  }

  /**
   * Removes the grantee's entry from the owner's folder of one role.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param role the role
   * @param roleFolders the owner's folder of each role
   * @return true when the entry is gone (or there is no such folder, or the name is
   *         INBOX, which only "Remove access" touches), false when the
   *         server refused
   */
  private boolean revokeRoleFolder(MailboxAclEngine engine,
                                   MailboxAclSession session,
                                   String identifier,
                                   FolderRole role,
                                   Map<FolderRole, String> roleFolders) {
    String folder = roleFolders == null ? null : roleFolders.get(role);
    if (StringUtils.isBlank(folder) || isInbox(folder)) {
      // INBOX is the share itself: only "Remove access" removes the entry there.
      return true;
    }
    try {
      engine.revoke(session, folder, identifier);
      return true;
    } catch (MailboxAclException e) {
      LOG.warn("The grantee's entry on the owner's {} folder could not be removed ({})", role, e.getCode());
      return false;
    }
  }

  /**
   * "Remove access" beyond INBOX: every other folder of the owner whose ACL names the
   * grantee -- including an entry written in another mail application -- and the folders
   * the grant recorded, in case the ACLs cannot be listed. A folder that refuses is
   * logged and left; INBOX, which is what the share is, has already gone. A server that
   * can no longer be asked -- the sweep of the folders cut short, or a DELETEACL on a lost
   * connection -- stops it with {@code UNREACHABLE}, before the share is ended, so the
   * owner can run "Remove access" again.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param delegation the row, for the folders its grant recorded
   * @throws MailboxAclException {@code UNREACHABLE} when the server can no longer be asked
   */
  private void revokeOtherFolders(MailboxAclEngine engine, MailboxAclSession session, String identifier, EmailDelegation delegation) {
    Set<String> folders = new LinkedHashSet<>();
    try {
      folders.addAll(engine.foldersHolding(session, identifier));
    } catch (MailboxAclException e) {
      rethrowUnreachable(e);
      LOG.debug("The owner's folders holding an access could not be listed ({})", e.getCode());
    }
    Map<FolderRole, String> roleFolders = delegation.getOwnerRoleFolders();
    for (FolderRole role : delegation.grantedRoleSet()) {
      if (roleFolders != null && StringUtils.isNotBlank(roleFolders.get(role))) {
        folders.add(roleFolders.get(role));
      }
    }
    for (String folder : folders) {
      if (OWNER_INBOX.equalsIgnoreCase(folder)) {
        continue;
      }
      try {
        engine.revoke(session, folder, identifier);
      } catch (MailboxAclException e) {
        rethrowUnreachable(e);
        LOG.warn("An access on one of the owner's folders could not be removed ({})", e.getCode());
      }
    }
  }

  // ---------------------------------------------------------------------------------
  // The owner's folders, one by one (EXO-90556)
  // ---------------------------------------------------------------------------------

  /**
   * The caller's own folders that can be shared one by one, for the invitation's folder
   * choice (EXO-90556, PO decision P-2): INBOX first, then Sent, Archive, Trash and Spam,
   * then the caller's other folders as a tree -- never Drafts, never a folder under
   * another user's or a shared namespace, at most {@link #getMaxFolders()} beside INBOX.
   * One LIST on the caller's own session; no ACL is read, so no access is given.
   *
   * @param ownerUsername the caller
   * @return the folders, each with no access
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code perFolderUnsupported} on a server that grants
   *           a whole mailbox at once
   * @throws MailboxAclException when the server does not support ACLs or cannot be asked
   */
  public DelegationFolders getOwnFolders(String ownerUsername) throws IllegalAccessException {
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    try (MailboxAclSession session = session(connector, ownerUsername, mailboxIdentifier(ownerSetting))) {
      requirePerFolder(engine.probe(session));
      List<OwnFolder> listed = engine.listOwnFolders(session);
      List<OwnFolder> shareable = shareableFolders(listed);
      List<DelegationFolder> folders = shareable.stream().map(folder -> describe(folder, null, null, true)).toList();
      return new DelegationFolders(folders, isTruncated(listed, shareable));
    }
  }

  /**
   * The owner's "Folders and access" list for one delegate (EXO-90556): every folder of
   * {@link #getOwnFolders}, each with the access the delegate holds there as the mail
   * server says it now -- one GETACL per folder, on the owner's own session. The server
   * is the truth: a folder shared in another mail application shows as shared, one whose
   * entry reads as no preset shows its letters raw. Nothing is written.
   *
   * @param ownerUsername the caller, the mailbox's owner
   * @param id the delegation id
   * @return the folders with their access
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code notChangeable} for a share no longer on the
   *           server or of another mailbox, {@code perFolderUnsupported} on a server that
   *           grants a whole mailbox at once, {@code wholeMailbox} for a share of the
   *           owner's whole mailbox (EXO-90816)
   * @throws MailboxAclException when the server does not support ACLs or cannot be asked
   */
  public DelegationFolders getFolderAccess(String ownerUsername, long id) throws ObjectNotFoundException, IllegalAccessException {
    EmailDelegation delegation = asOwner(ownerUsername, id);
    requireOnTheServer(delegation);
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    requireThisMailbox(delegation, connector, ownerMailbox);
    String identifier = identifierOf(delegation, connector);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requirePerFolder(capabilities);
      requireFolderScoped(engine, session, capabilities, delegation, identifier);
      List<OwnFolder> listed = engine.listOwnFolders(session);
      List<OwnFolder> shareable = shareableFolders(listed);
      // Every folder's list in one read: the engine answers them in as few calls as its
      // server allows (EXO-90816).
      Map<String, List<MailboxAce>> acls = engine.listAcls(session, shareable.stream().map(OwnFolder::fullName).toList());
      List<DelegationFolder> folders = new ArrayList<>();
      for (OwnFolder folder : shareable) {
        folders.add(accessOn(engine, folder, acls.get(folder.fullName()), identifier));
      }
      return new DelegationFolders(folders, isTruncated(listed, shareable));
    }
  }

  /**
   * The owner's "Folders and access" save (EXO-90556): for each folder asked, the access
   * the delegate is to hold there -- Reader, Editor, or not shared.
   * <ul>
   * <li><b>Only the owner's own folders.</b> Every name is checked, before anything is
   * written, against the folders the owner's own session lists now, exactly -- never a
   * folder under another user's or a shared namespace, where the owner's own
   * administer right would otherwise let this write another mailbox's ACL. INBOX (the
   * share itself: "Change access", "Remove access") and Drafts (never shared, PO
   * decision Q-2) are refused.</li>
   * <li><b>The role is the server's.</b> A folder's role is read on the owner's session,
   * never taken from the request, so an Editor on the owner's Trash never holds
   * {@code e} (PO decision Q-1), and an Editor holds it on the owner's other folders
   * (PO decision P-1).</li>
   * <li><b>Folder by folder, nothing undone.</b> Each folder is its own write; one
   * refused does not undo another, and each gets its outcome. A narrower access the
   * server refuses removes the delegate's entry instead ({@code REMOVED}), and one that
   * refuses that too keeps the wider access and says so ({@code NOT_NARROWED}). A lost
   * connection stops the loop: the folders not reached say so.</li>
   * <li><b>What the delegate's screens read follows at once where it narrows.</b> A
   * folder no longer shared is dropped from the delegate's registered folders, with the
   * mail mirrored under it; a folder narrowed to Reader has the delegate's recorded
   * letters narrowed. A widening waits for the delegate's next discovery: only the
   * server's answer to the delegate widens what eXo shows them.</li>
   * <li><b>What is recorded.</b> The role folders the share covers and the owner's
   * exceptions to the preset on them; the owner's other folders are never recorded --
   * the server's ACL is their truth. On a share written before folders were shared, this
   * is the owner's explicit consent to share more (PO decision P-4): INBOX is granted
   * again to the preset's letters of today, as "Extend access" does.</li>
   * </ul>
   * Owner only, on the owner's own session; the delegate is not notified (PO decision
   * P-8). A share made in the mail server's own interface may be changed too (PO
   * decision P-6) -- the interface asks the owner to confirm the replacement first.
   *
   * @param ownerUsername the caller, the mailbox's owner
   * @param id the delegation id
   * @param changes the folders and the access for each, in the order to write them
   * @return the row as it now stands and each folder's outcome
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws IllegalArgumentException {@code folderAccessInvalid} for an empty, repeated,
   *           oversized or incomplete request, {@code folderUnknown} for a name that is
   *           not one of the owner's shareable folders, {@code folderNotEditable} for
   *           INBOX or Drafts, {@code notChangeable} for a share no longer on the server,
   *           of another mailbox, or ended while the server was asked,
   *           {@code perFolderUnsupported} on a per-mailbox server, {@code wholeMailbox}
   *           for a share of the owner's whole mailbox (EXO-90816)
   * @throws MailboxAclException when the server does not support ACLs or cannot be asked
   *           before the first folder, or no longer records the share on INBOX
   */
  public FolderAccessUpdate setFolderAccess(String ownerUsername,
                                            long id,
                                            List<FolderAccessChange> changes) throws ObjectNotFoundException,
                                                                             IllegalAccessException {
    Map<String, FolderAccess> asked = validChanges(changes);
    EmailDelegation delegation = asOwner(ownerUsername, id);
    requireOnTheServer(delegation);
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    requireThisMailbox(delegation, connector, ownerMailbox);
    String identifier = identifierOf(delegation, connector);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    DelegationPreset preset = delegation.getPreset();
    boolean consentToShareMore = delegation.isInboxOnly() && delegation.getOrigin() == DelegationOrigin.EXO && preset != null
        && preset.isGrantable();
    Set<FolderRole> granted = delegation.grantedRoleSet();
    Map<FolderRole, FolderAccess> exceptions = new EnumMap<>(FolderRole.class);
    if (delegation.getFolderAccess() != null) {
      exceptions.putAll(delegation.getFolderAccess());
    }
    Map<FolderRole, String> roleFolders = new EnumMap<>(FolderRole.class);
    if (delegation.getOwnerRoleFolders() != null) {
      roleFolders.putAll(delegation.getOwnerRoleFolders());
    }
    List<FolderAccessResult> results = new ArrayList<>();
    Map<String, MailboxRights> narrowed = new HashMap<>();
    List<String> unshared = new ArrayList<>();
    Set<String> ownerNames = new HashSet<>();
    MailboxAce inbox = null;
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requirePerFolder(capabilities);
      requireFolderScoped(engine, session, capabilities, delegation, identifier);
      List<OwnFolder> listed = engine.listOwnFolders(session);
      listed.forEach(folder -> ownerNames.add(folder.fullName()));
      Map<String, OwnFolder> byName = new HashMap<>();
      shareableFolders(listed).forEach(folder -> byName.put(folder.fullName(), folder));
      for (String name : asked.keySet()) {
        requireEditable(name, byName, listed);
      }
      // The owner's role folders as they are named now.
      rolesAsListed(listed).forEach(roleFolders::put);
      if (consentToShareMore) {
        // The owner's explicit consent to share more than INBOX, as "Extend access" is:
        // INBOX to the preset's letters of today first (PO decisions P-4, Q-4).
        requireOnInbox(engine, session, identifier);
        inbox = recorded(engine, session, identifier, engine.grant(session, OWNER_INBOX, identifier, preset, engine.myRights(session, OWNER_INBOX)));
      }
      boolean reachable = true;
      for (Map.Entry<String, FolderAccess> change : asked.entrySet()) {
        OwnFolder folder = byName.get(change.getKey());
        FolderAccess access = change.getValue();
        FolderAccessResult.Outcome outcome;
        if (!reachable) {
          outcome = FolderAccessResult.Outcome.NOT_REACHED;
        } else {
          try {
            outcome = writeFolderAccess(engine, session, identifier, folder, access, narrowed);
          } catch (MailboxAclException e) {
            LOG.info("The mail server could not be reached while sharing the owner's folders ({})", e.getCode());
            reachable = false;
            outcome = FolderAccessResult.Outcome.NOT_REACHED;
          }
        }
        results.add(new FolderAccessResult(folder.fullName(), access, outcome));
        boolean gone = outcome == FolderAccessResult.Outcome.REMOVED
            || (outcome == FolderAccessResult.Outcome.DONE && access == FolderAccess.NONE);
        if (gone) {
          unshared.add(folder.fullName());
        }
        FolderRole role = folder.role();
        if (role != null && FolderRole.GRANTED.contains(role)) {
          if (gone) {
            // "Not shared" is the owner's choice when it takes something away -- a role
            // the share covered or set apart -- or when this save is the consent of a
            // share of INBOX alone (PO decision P-4). A role folder the server refused
            // and nobody touched stays what it was: said refused, offered by Extend.
            if (granted.remove(role) || exceptions.containsKey(role) || consentToShareMore) {
              exceptions.put(role, FolderAccess.NONE);
            }
          } else if (outcome == FolderAccessResult.Outcome.DONE) {
            granted.add(role);
            exceptions.put(role, access);
          }
        }
      }
    }
    // The owner's mail leaves the delegate's screens now, whatever becomes of the row.
    for (String folder : unshared) {
      dropDelegatedFolderTree(delegation, folder, false, ownerNames);
    }
    narrowed.forEach((folder, written) -> narrowDelegatedFolder(delegation, folder, written, ownerNames));
    boolean recordsRoles = delegation.getGrantedRoles() != null || delegation.getOrigin() == DelegationOrigin.EXO;
    String grantedRoles = recordsRoles ? EmailDelegation.grantedRolesOf(granted) : null;
    EmailDelegation updated;
    if (inbox != null) {
      MailboxRights inboxRights = inbox.rights() == null ? MailboxRights.NONE : inbox.rights();
      DelegationPreset recorded = inbox.preset() == null || inbox.preset() == DelegationPreset.CUSTOM ? preset : inbox.preset();
      updated = emailDelegationStorage.updateGrantedRights(ownerUsername,
                                                           id,
                                                           recorded,
                                                           inboxRights.letters(),
                                                           inbox.nativeRights(),
                                                           identifier,
                                                           new Date(),
                                                           grantedRoles,
                                                           roleFolders);
      preset = recorded;
    } else {
      updated = delegation;
    }
    if (updated != null) {
      updated = emailDelegationStorage.updateFolderGrants(ownerUsername,
                                                          id,
                                                          grantedRoles,
                                                          roleFolders,
                                                          EmailDelegation.withoutPreset(exceptions, preset));
    }
    if (updated == null) {
      // Revoked or gone meanwhile: the owner's next reconcile reads the server's ACL.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    // The delegate's folders follow at their next pass, not a quarter-hour later.
    markDiscoveryDue(id);
    // Outcomes counted, not listed: a folder's name is the owner's own data.
    LOG.info("Mailbox delegation folders changed: actor={} ownerMailbox={} grantee={} identifier={} folders={} done={}",
             ownerUsername,
             updated.getOwnerMailbox(),
             updated.getGranteeId(),
             identifier,
             results.size(),
             results.stream().filter(result -> result.outcome() == FolderAccessResult.Outcome.DONE).count());
    return new FolderAccessUpdate(updated, results);
  }

  /**
   * Sets, changes or withdraws the owner's consent to one grantee writing mail in her name
   * (EXO-90582, phase 3): {@link SendMode#ON_BEHALF} -- the owner as the author, the
   * grantee as the sender -- {@link SendMode#AS} -- the owner alone -- or
   * {@link SendMode#NONE}. What is written is one field of the share and its date, and
   * the server's last refusal cleared: a consent set again is a fresh one. Nothing here
   * sends a mail or writes a header, and no ACL letter is written: RFC 4314 has no right
   * that says "send", so on an IMAP server eXo alone holds the consent and, from the send
   * path, enforces it; an engine that has a word for it on the server
   * ({@code sendModeOnServer}) writes it there too.
   * <p>
   * Owner only, and only the owner's own row: resolved with the caller as owner, so
   * anybody else asking gets "no such delegation", which does not even say the row
   * exists. Only a share on offer or in use carries a consent -- a pending one may, and
   * its grantee finds it on accepting (PO decision Q-B); never a share made in the mail
   * server's own interface (PO decision Q-A). The preset, the folders and the share's
   * status are left as they stand.
   * <p>
   * A consent is checked before anything is asked of the server: switched off, or a shape
   * the connector does not declare, is refused without a session. Then, on the owner's
   * own session: the server must support sharing, declare the shape too, and still name
   * the grantee on INBOX -- a share removed in another mail application is not given a
   * consent. A withdrawal is never refused for any of those: switched off, undeclared,
   * unsupported or unreachable, taking the consent back is always the owner's to do. It
   * is recorded first, then taken off the server where an engine wrote it there; a
   * server-side copy that cannot be taken off is logged and left.
   *
   * @param ownerUsername the caller, the mailbox's owner
   * @param id the delegation id
   * @param requestedMode NONE, ON_BEHALF or AS, as the request names it
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   * @throws IllegalAccessException when the caller has no connected mailbox, for a
   *           consent (a withdrawal needs none)
   * @throws IllegalArgumentException {@code emailConnector.sendMode.invalid} for an
   *           unknown mode, {@code .disabled} when switched off, {@code .unsupported} for a
   *           shape the connector or the server does not declare,
   *           {@code emailConnector.delegation.notChangeable} for a share that is not on
   *           offer or in use, was made in the mail server's own interface, is of another
   *           mailbox than the one connected, is no longer on INBOX, or ended while the
   *           server was being asked
   * @throws MailboxAclException when, for a consent, the server does not support sharing
   *           or cannot be asked
   */
  public EmailDelegation setSendMode(String ownerUsername, long id, String requestedMode) throws ObjectNotFoundException,
                                                                                           IllegalAccessException {
    SendMode mode = SendMode.of(requestedMode);
    if (mode == null) {
      throw new IllegalArgumentException(SEND_MODE_INVALID_MESSAGE);
    }
    EmailDelegation delegation = asOwner(ownerUsername, id);
    if (!isLive(delegation)) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    SendMode previous = delegation.getSendMode() == null ? SendMode.NONE : delegation.getSendMode();
    if (mode != SendMode.NONE) {
      grantSendMode(ownerUsername, delegation, mode);
    }
    // A withdrawal is recorded before the server is asked anything: eXo's record is what
    // the send path reads, and it must not wait on a login.
    EmailDelegation updated = emailDelegationStorage.updateSendMode(ownerUsername, id, mode);
    if (updated == null) {
      // Ended while the server was being asked: the owner's next reconcile reads it.
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    if (mode == SendMode.NONE) {
      withdrawSendModeOnServer(ownerUsername, delegation);
    }
    LOG.info("Mailbox send mode set: actor={} ownerMailbox={} grantee={} mode={} previous={}",
             ownerUsername,
             updated.getOwnerMailbox(),
             updated.getGranteeId(),
             mode,
             previous);
    if (mode != previous) {
      publish(EmailDelegationEventType.SEND_MODE_CHANGED, ownerUsername, updated);
    }
    return updated;
  }

  /**
   * The checks and the server's part of a consent to writing in the owner's name
   * (EXO-90582): the administrator's declaration first, without a session; then, on the
   * owner's own session, the server's support and declaration, and the grantee still on
   * INBOX; the engine's own write where it has one.
   *
   * @param ownerUsername the owner
   * @param delegation the owner's live row
   * @param mode ON_BEHALF or AS
   * @throws IllegalAccessException when the owner has no connected mailbox
   * @throws IllegalArgumentException as {@link #setSendMode} says
   * @throws MailboxAclException when the server does not support sharing or cannot be asked
   */
  private void grantSendMode(String ownerUsername, EmailDelegation delegation, SendMode mode) throws IllegalAccessException {
    if (delegation.getOrigin() == DelegationOrigin.SERVER) {
      // Never written into a share eXo did not make (PO decision Q-A).
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
    UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
    EmailConnector connector = connectorOf(ownerSetting);
    String ownerMailbox = mailboxIdentifier(ownerSetting);
    requireThisMailbox(delegation, connector, ownerMailbox);
    // Before any session: a shape nobody declared costs no IMAP login.
    if (!SendMode.isEnabled()) {
      throw new IllegalArgumentException(SEND_MODE_DISABLED_MESSAGE);
    }
    if (!SendMode.declaredFor(connector.getId()).contains(mode)) {
      throw new IllegalArgumentException(SEND_MODE_UNSUPPORTED_MESSAGE);
    }
    String identifier = identifierOf(delegation, connector);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requireSupported(capabilities);
      if (!capabilities.sendModes().contains(mode)) {
        throw new IllegalArgumentException(SEND_MODE_UNSUPPORTED_MESSAGE);
      }
      // A share the owner removed in another mail application is not given a consent.
      requireOnInbox(engine, session, identifier);
      if (capabilities.sendModeOnServer()) {
        engine.grantSendMode(session, identifier, mode);
      }
    }
  }

  /**
   * The server's part of a withdrawal of the consent to writing in the owner's name
   * (EXO-90582), best effort: only an engine that wrote it on the server has anything to
   * take off, and only on the mailbox the owner is connected to now. Nothing here refuses
   * the withdrawal -- eXo's own record is what the send path reads, and taking it back is
   * always the owner's to do.
   *
   * @param ownerUsername the owner
   * @param delegation the owner's live row
   */
  private void withdrawSendModeOnServer(String ownerUsername, EmailDelegation delegation) {
    try {
      UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
      EmailConnector connector = connectorOf(ownerSetting);
      String ownerMailbox = mailboxIdentifier(ownerSetting);
      if (!connector.getId().equals(delegation.getConnectorId()) || !ownerMailbox.equalsIgnoreCase(delegation.getOwnerMailbox())) {
        return;
      }
      MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
      try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
        MailboxAclCapabilities capabilities = engine.probe(session);
        if (capabilities.supported() && capabilities.sendModeOnServer()) {
          engine.revokeSendMode(session, identifierOf(delegation, connector));
        }
      }
    } catch (IllegalAccessException | IllegalArgumentException | MailboxAclException e) {
      LOG.info("The consent to write in the name of {} could not be taken off the mail server for {}; eXo's is withdrawn",
               delegation.getOwnerMailbox(),
               delegation.getGranteeId());
      LOG.debug("Withdrawal on the server failed", e);
    }
  }

  /**
   * Whether a share is on offer or in use: the only states a consent to writing in the
   * owner's name lives in (EXO-90582).
   *
   * @param delegation the row
   * @return true for PENDING or ACCEPTED
   */
  private static boolean isLive(EmailDelegation delegation) {
    return delegation.getStatus() == DelegationStatus.PENDING || delegation.getStatus() == DelegationStatus.ACCEPTED;
  }

  /**
   * Takes the owner's consent to writing in her name off a row the write just ended
   * (EXO-90582): revoke, decline, leave, a share found withdrawn or gone, and one the
   * server lists again. After the write and not before it, so a consent written while that
   * write was on its way goes too; a row the write left live keeps its consent. The
   * answer carries no consent either way the row now stands ended.
   *
   * @param written the row as the ending write left it
   * @return the same row, without a consent when it is no longer live
   */
  private EmailDelegation withoutSendMode(EmailDelegation written) {
    if (written == null || written.getId() == null || isLive(written)) {
      return written;
    }
    emailDelegationStorage.clearSendModeIfEnded(written.getId());
    written.setSendMode(null);
    written.setSendModeDate(null);
    written.setSendRefusedDate(null);
    written.setSendRefusedMode(null);
    return written;
  }

  /**
   * After the owner renamed or deleted one of their folders from eXo (EXO-90556): the
   * delegates' copies under the old name go at once -- the server no longer has it -- and,
   * after a rename, each entry an eXo-made share holds on the renamed folder (or a folder
   * inside it) is written again under the new name, with exactly the letters it holds.
   * Dovecot moves the ACL with a renamed folder but hides it from the delegate until the
   * next SETACL (EXO-90552, and live on 2026-09-24: an identical SETACL restores the
   * folder and the folders inside it); another server takes the same grant as the no-op
   * it is. Never a widening: an entry whose letters the preset's grant would not write
   * again exactly (lrswit read as an Editor, where the grant writes lrswite) is left as
   * it is, and so is an entry that reads as no preset or belongs to a share made in the
   * mail server's own interface.
   * <p>
   * On the owner's own session, on the owner's own action; best effort: the rename or
   * the delete has happened, and nothing here undoes it or fails it. A mailbox shared
   * with nobody costs nothing; one shared costs one listing of the owner's folders, which
   * names the delegates' copies for sure.
   *
   * @param ownerUsername the owner, who renamed or deleted the folder
   * @param oldName the folder's full name before
   * @param newName its full name after a rename, null after a delete
   */
  public void ownerFolderChanged(String ownerUsername, String oldName, String newName) {
    if (StringUtils.isBlank(ownerUsername) || StringUtils.isBlank(oldName)) {
      return;
    }
    try {
      List<EmailDelegation> shares = emailDelegationStorage.getGranted(ownerUsername)
                                                           .stream()
                                                           .filter(row -> row.getStatus() == DelegationStatus.ACCEPTED
                                                               || row.getStatus() == DelegationStatus.PENDING)
                                                           .toList();
      if (shares.isEmpty()) {
        return;
      }
      UserEmailSetting ownerSetting = connectedSetting(ownerUsername);
      EmailConnector connector = connectorOf(ownerSetting);
      String ownerMailbox = mailboxIdentifier(ownerSetting);
      shares = shares.stream()
                     .filter(row -> connector.getId().equals(row.getConnectorId()) && ownerMailbox.equalsIgnoreCase(row.getOwnerMailbox()))
                     .toList();
      if (shares.isEmpty()) {
        return;
      }
      // The owner's listing names the delegates' old copies for sure: read anyway after a
      // rename, to write the grants again; read for it alone after a delete.
      Set<String> ownerNames = null;
      try {
        ownerNames = newName != null ? regrantRenamed(connector, ownerUsername, ownerMailbox, shares, newName)
                                     : listOwnerNames(connector, ownerUsername, ownerMailbox);
      } catch (RuntimeException e) {
        // The old copies still go, by the names that need no listing.
        LOG.info("{}'s folders could not be listed after a rename or a delete", ownerUsername, e);
      }
      for (EmailDelegation share : shares) {
        dropDelegatedFolderTree(share, oldName, true, ownerNames);
      }
      shares.forEach(share -> markDiscoveryDue(share.getId()));
    } catch (IllegalAccessException | RuntimeException e) {
      LOG.warn("The shares of {}'s renamed or deleted folder could not follow it", ownerUsername, e);
    }
  }

  /**
   * The grants again under a renamed folder's new name, and under every folder inside it
   * -- see {@link #ownerFolderChanged}.
   *
   * @param connector the owner's connector
   * @param ownerUsername the owner
   * @param ownerMailbox the owner's mailbox
   * @param shares the owner's shares in use or on offer on that mailbox
   * @param newName the renamed folder's full name
   * @return every folder name of the owner's mailbox, as listed; null on a server that
   *         does not share folder by folder
   */
  private Set<String> regrantRenamed(EmailConnector connector,
                                     String ownerUsername,
                                     String ownerMailbox,
                                     List<EmailDelegation> shares,
                                     String newName) {
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      if (engine.probe(session).grantGranularity() != GrantGranularity.FOLDER) {
        return null;
      }
      List<OwnFolder> listed = engine.listOwnFolders(session);
      Set<String> ownerNames = new HashSet<>();
      listed.forEach(folder -> ownerNames.add(folder.fullName()));
      List<OwnFolder> renamed = listed.stream()
                                      .filter(folder -> folder.fullName().equals(newName)
                                          || folder.fullName().startsWith(newName + folder.delimiter()))
                                      .limit(getMaxFolders())
                                      .toList();
      for (OwnFolder folder : renamed) {
        List<MailboxAce> acl;
        try {
          acl = engine.listAcl(session, folder.fullName());
        } catch (MailboxAclException e) {
          LOG.debug("The ACL of a renamed folder could not be read ({})", e.getCode());
          continue;
        }
        for (EmailDelegation share : shares) {
          if (share.getOrigin() != DelegationOrigin.EXO) {
            // A share made in the mail server's own interface is never rewritten by eXo.
            continue;
          }
          String identifier = share.getGranteeMailbox();
          MailboxAce ace = aceOf(acl, identifier);
          if (ace != null && ace.scope() == AclScope.MAILBOX) {
            // The access rides the whole mailbox, not the folder (EXO-90816): nothing to
            // write again, and a folder entry written here would be one eXo never shared.
            continue;
          }
          MailboxRights held = ace == null || ace.rights() == null ? MailboxRights.NONE : ace.rights();
          DelegationPreset preset = ace == null ? null : engine.presetOf(held);
          if (preset == null || !preset.isGrantable()) {
            continue;
          }
          try {
            MailboxRights ownerRights = engine.myRights(session, folder.fullName());
            if (!engine.lettersFor(preset, folder.role()).intersect(ownerRights).equals(held)) {
              // The same letters or nothing: a preset reading of letters the grant would
              // not write -- lrswit where it writes lrswite -- is never widened here.
              continue;
            }
            engine.grant(session, folder.fullName(), identifier, preset, ownerRights, folder.role());
          } catch (MailboxAclException e) {
            LOG.info("A share of a renamed folder could not be written again ({})", e.getCode());
          }
        }
      }
      return ownerNames;
    }
  }

  /**
   * Every folder name of the owner's mailbox, read on the owner's own session, after a
   * delete from eXo: see {@link #ownerFolderChanged}.
   *
   * @param connector the owner's connector
   * @param ownerUsername the owner
   * @param ownerMailbox the owner's mailbox
   * @return the names; null on a server that does not share folder by folder or cannot
   *         list them
   */
  private Set<String> listOwnerNames(EmailConnector connector, String ownerUsername, String ownerMailbox) {
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    try (MailboxAclSession session = session(connector, ownerUsername, ownerMailbox)) {
      return engine.probe(session).grantGranularity() == GrantGranularity.FOLDER ? ownerNamesOf(engine, session) : null;
    }
  }

  /**
   * Every folder name of the owner's mailbox, for naming a delegate's copy for sure; null
   * when the server cannot list them, which names nothing.
   *
   * @param engine the engine
   * @param session the owner's session
   * @return the names, or null
   */
  private static Set<String> ownerNamesOf(MailboxAclEngine engine, MailboxAclSession session) {
    try {
      Set<String> names = new HashSet<>();
      engine.listOwnFolders(session).forEach(folder -> names.add(folder.fullName()));
      return names;
    } catch (MailboxAclException e) {
      LOG.debug("The owner's folders could not be listed ({})", e.getCode());
      return null;
    }
  }

  /**
   * One folder's change, written on the owner's session: DELETEACL for NONE, SETACL with
   * the role's letters for a preset, and for Reader, the entry removed when the server
   * refuses the narrower letters.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param folder the owner's folder
   * @param access the access asked for
   * @param narrowed where to record the letters written by a grant, by folder
   * @return the outcome
   * @throws MailboxAclException {@code UNREACHABLE} when the server can no longer be asked
   */
  private FolderAccessResult.Outcome writeFolderAccess(MailboxAclEngine engine,
                                                       MailboxAclSession session,
                                                       String identifier,
                                                       OwnFolder folder,
                                                       FolderAccess access,
                                                       Map<String, MailboxRights> narrowed) {
    if (access == FolderAccess.NONE) {
      return removeEntry(engine, session, identifier, folder.fullName()) ? FolderAccessResult.Outcome.DONE
                                                                         : FolderAccessResult.Outcome.REFUSED;
    }
    try {
      MailboxAce written = engine.grant(session,
                                        folder.fullName(),
                                        identifier,
                                        access.preset(),
                                        engine.myRights(session, folder.fullName()),
                                        folder.role());
      // What was written bounds what the delegate's screens read, now: an intersection,
      // so an Editor over a wider entry narrows too and nothing ever widens.
      narrowed.put(folder.fullName(), written.rights() == null ? access.preset().rights() : written.rights());
      return FolderAccessResult.Outcome.DONE;
    } catch (MailboxAclException e) {
      rethrowUnreachable(e);
      if (MailboxAclException.NOTHING_TO_GRANT.equals(e.getCode())) {
        return FolderAccessResult.Outcome.NOTHING_TO_GRANT;
      }
      LOG.info("The owner's folder could not be given access {} ({})", access, e.getCode());
      if (access != FolderAccess.READER) {
        return FolderAccessResult.Outcome.REFUSED;
      }
      // Rather no access than a wider one than the owner asked for.
      return removeEntry(engine, session, identifier, folder.fullName()) ? FolderAccessResult.Outcome.REMOVED
                                                                         : FolderAccessResult.Outcome.NOT_NARROWED;
    }
  }

  /**
   * DELETEACL of the grantee's entry on one of the owner's folders.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @param folder the folder's full name
   * @return true when the entry is gone, false when the server refused
   * @throws MailboxAclException {@code UNREACHABLE} when the server can no longer be asked
   */
  private boolean removeEntry(MailboxAclEngine engine, MailboxAclSession session, String identifier, String folder) {
    try {
      engine.revoke(session, folder, identifier);
      return true;
    } catch (MailboxAclException e) {
      rethrowUnreachable(e);
      LOG.info("The grantee's entry on one of the owner's folders could not be removed ({})", e.getCode());
      return false;
    }
  }

  /**
   * Lets a lost connection through as what it is: the loop stops there.
   *
   * @param e the failure
   * @throws MailboxAclException the same failure, when it is {@code UNREACHABLE}
   */
  private static void rethrowUnreachable(MailboxAclException e) {
    if (MailboxAclException.UNREACHABLE.equals(e.getCode())) {
      throw e;
    }
  }

  /**
   * One folder as the owner's list shows it, with the delegate's access read from the
   * folder's ACL. An ACL that could not be read is said so, not guessed.
   *
   * @param engine the engine
   * @param folder the owner's folder
   * @param acl the folder's entries, null when they could not be read
   * @param identifier the grantee as the server names them
   * @return the entry
   */
  private DelegationFolder accessOn(MailboxAclEngine engine, OwnFolder folder, List<MailboxAce> acl, String identifier) {
    if (acl == null) {
      LOG.debug("The ACL of one of the owner's folders could not be read");
      return describe(folder, null, null, false);
    }
    MailboxAce ace = aceOf(acl, identifier);
    if (ace == null) {
      return describe(folder, FolderAccess.NONE, null, true);
    }
    MailboxRights rights = Objects.requireNonNullElse(ace.rights(), MailboxRights.NONE);
    FolderAccess access = FolderAccess.of(engine.presetOf(rights));
    return describe(folder, access, access == null ? rights.letters() : null, true);
  }

  /**
   * An identifier's entry in an ACL, compared as the servers do, ignoring case.
   *
   * @param acl the entries
   * @param identifier the identifier
   * @return the entry, or null
   */
  private static MailboxAce aceOf(List<MailboxAce> acl, String identifier) {
    if (acl == null || identifier == null) {
      return null;
    }
    return acl.stream().filter(ace -> ace != null && identifier.equalsIgnoreCase(ace.identifier())).findFirst().orElse(null);
  }

  /**
   * One folder of the owner's list.
   *
   * @param folder the owner's folder
   * @param access the delegate's access, null when unknown or no preset
   * @param rights the raw letters of an entry that reads as no preset
   * @param readable whether the ACL could be read
   * @return the entry
   */
  private static DelegationFolder describe(OwnFolder folder, FolderAccess access, String rights, boolean readable) {
    String delimiter = StringUtils.defaultIfEmpty(folder.delimiter(), "/");
    int last = folder.fullName().lastIndexOf(delimiter);
    String parent = last > 0 ? folder.fullName().substring(0, last) : null;
    int depth = StringUtils.countMatches(folder.fullName(), delimiter);
    return new DelegationFolder(folder.fullName(),
                                StringUtils.defaultIfBlank(folder.displayName(), folder.fullName()),
                                delimiter,
                                parent,
                                depth,
                                folder.role(),
                                access,
                                rights,
                                readable,
                                !isInbox(folder.fullName()));
  }

  /**
   * The owner's folders that can be shared one by one, in the order the list shows them:
   * INBOX first (listed as the share itself, not editable), then the role folders in
   * grant order, then the others as a tree, segment by segment; never Drafts; at most
   * {@link #getMaxFolders()} beside INBOX -- the delegate's discovery registers no more.
   *
   * @param listed the owner's own folders
   * @return the shareable folders
   */
  private List<OwnFolder> shareableFolders(List<OwnFolder> listed) {
    List<OwnFolder> others = candidates(listed);
    others.sort(Comparator.comparing((OwnFolder folder) -> folder.role() == null ? Integer.MAX_VALUE : folder.role().ordinal())
                          .thenComparing(EmailDelegationService::treeOrder));
    List<OwnFolder> shareable = new ArrayList<>();
    shareable.add(listed.stream()
                        .filter(folder -> isInbox(folder.fullName()))
                        .findFirst()
                        .orElse(new OwnFolder(OWNER_INBOX, OWNER_INBOX, "/", null)));
    shareable.addAll(others.subList(0, Math.min(others.size(), getMaxFolders())));
    return shareable;
  }

  /**
   * The owner's folders beside INBOX that could be shared, uncapped: never Drafts.
   *
   * @param listed the owner's own folders
   * @return the folders, a new list
   */
  private static List<OwnFolder> candidates(List<OwnFolder> listed) {
    List<OwnFolder> others = new ArrayList<>();
    for (OwnFolder folder : listed == null ? List.<OwnFolder> of() : listed) {
      if (folder != null && StringUtils.isNotBlank(folder.fullName()) && !isInbox(folder.fullName())
          && folder.role() != FolderRole.DRAFTS) {
        others.add(folder);
      }
    }
    return others;
  }

  /**
   * Whether the owner's mailbox has more shareable folders than the list shows.
   *
   * @param listed the owner's own folders
   * @param shareable the ones listed, INBOX included
   * @return true when some are left out
   */
  private static boolean isTruncated(List<OwnFolder> listed, List<OwnFolder> shareable) {
    return candidates(listed).size() > shareable.size() - 1;
  }

  /**
   * The key a folder sorts by in the tree: its path, segment by segment, so a folder's
   * children come right after it whatever characters its siblings' names hold.
   *
   * @param folder the folder
   * @return the key
   */
  private static String treeOrder(OwnFolder folder) {
    String delimiter = StringUtils.defaultIfEmpty(folder.delimiter(), "/");
    return String.join("\u0000", StringUtils.splitByWholeSeparatorPreserveAllTokens(folder.fullName(), delimiter))
                 .toLowerCase(Locale.ROOT);
  }

  /**
   * The owner's role folders as the listing names them.
   *
   * @param listed the owner's own folders
   * @return the folder of each role found
   */
  private static Map<FolderRole, String> rolesAsListed(List<OwnFolder> listed) {
    Map<FolderRole, String> roles = new EnumMap<>(FolderRole.class);
    for (OwnFolder folder : listed == null ? List.<OwnFolder> of() : listed) {
      if (folder != null && folder.role() != null && folder.role() != FolderRole.DRAFTS && !isInbox(folder.fullName())) {
        roles.putIfAbsent(folder.role(), folder.fullName());
      }
    }
    return roles;
  }

  /**
   * Whether a folder name is INBOX, which RFC 3501 names case-insensitively.
   *
   * @param name the full name
   * @return true for INBOX
   */
  private static boolean isInbox(String name) {
    return OWNER_INBOX.equalsIgnoreCase(name);
  }

  /**
   * Refuses a folder change the owner may not make here: INBOX, Drafts, or a name that is
   * not one of the owner's shareable folders now.
   *
   * @param name the folder named
   * @param shareable the owner's shareable folders, by full name
   * @param listed every folder the owner's session lists
   * @throws IllegalArgumentException {@code folderNotEditable} or {@code folderUnknown}
   */
  private static void requireEditable(String name, Map<String, OwnFolder> shareable, List<OwnFolder> listed) {
    if (isInbox(name) || listed.stream().anyMatch(folder -> folder.role() == FolderRole.DRAFTS && folder.fullName().equals(name))) {
      throw new IllegalArgumentException(FOLDER_NOT_EDITABLE_MESSAGE);
    }
    if (!shareable.containsKey(name)) {
      throw new IllegalArgumentException(FOLDER_UNKNOWN_MESSAGE);
    }
  }

  /**
   * A folder request, checked before anything is asked of the server: at least one
   * change, at most {@link #getMaxFolders()}, each with a folder and an access, no folder
   * twice.
   *
   * @param changes the request
   * @return the changes in order, by folder name
   * @throws IllegalArgumentException {@code folderAccessInvalid}
   */
  private Map<String, FolderAccess> validChanges(List<FolderAccessChange> changes) {
    if (changes == null || changes.isEmpty() || changes.size() > getMaxFolders()) {
      throw new IllegalArgumentException(FOLDER_ACCESS_INVALID_MESSAGE);
    }
    Map<String, FolderAccess> asked = new LinkedHashMap<>();
    for (FolderAccessChange change : changes) {
      if (change == null || StringUtils.isBlank(change.folder()) || change.access() == null
          || asked.put(change.folder(), change.access()) != null) {
        throw new IllegalArgumentException(FOLDER_ACCESS_INVALID_MESSAGE);
      }
    }
    return asked;
  }

  /**
   * An invitation's per-role choice, checked: only Sent, Archive, Trash and Spam, each
   * with an access.
   *
   * @param roleAccess the choice, possibly null
   * @return the choice, empty when none
   * @throws IllegalArgumentException {@code folderAccessInvalid}
   */
  private static Map<FolderRole, FolderAccess> validRoleAccess(Map<FolderRole, FolderAccess> roleAccess) {
    Map<FolderRole, FolderAccess> valid = new EnumMap<>(FolderRole.class);
    if (roleAccess == null) {
      return valid;
    }
    roleAccess.forEach((role, access) -> {
      if (role == null || !FolderRole.GRANTED.contains(role) || access == null) {
        throw new IllegalArgumentException(FOLDER_ACCESS_INVALID_MESSAGE);
      }
      valid.put(role, access);
    });
    return valid;
  }

  /**
   * Refuses a share no longer on the server: nothing of it is the owner's to change.
   *
   * @param delegation the owner's row
   * @throws IllegalArgumentException {@code notChangeable} for a revoked or gone share
   */
  private static void requireOnTheServer(EmailDelegation delegation) {
    if (delegation.getStatus() == DelegationStatus.REVOKED || delegation.getStatus() == DelegationStatus.GONE) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
  }

  /**
   * Refuses a row of a mailbox the owner is no longer connected to: a write from it would
   * land on the mailbox connected now, which the row never covered.
   *
   * @param delegation the owner's row
   * @param connector the owner's connector now
   * @param ownerMailbox the owner's mailbox now
   * @throws IllegalArgumentException {@code notChangeable}
   */
  private static void requireThisMailbox(EmailDelegation delegation, EmailConnector connector, String ownerMailbox) {
    if (!connector.getId().equals(delegation.getConnectorId()) || !ownerMailbox.equalsIgnoreCase(delegation.getOwnerMailbox())) {
      throw new IllegalArgumentException(NOT_CHANGEABLE_MESSAGE);
    }
  }

  /**
   * Refuses per-folder access on a server that does not grant per folder.
   *
   * @param capabilities the server's
   * @throws MailboxAclException when the server does not support ACLs at all
   * @throws IllegalArgumentException {@code perFolderUnsupported} on a per-mailbox server
   */
  private void requirePerFolder(MailboxAclCapabilities capabilities) {
    requireSupported(capabilities);
    if (capabilities.grantGranularity() != GrantGranularity.FOLDER) {
      throw new IllegalArgumentException(PER_FOLDER_UNSUPPORTED_MESSAGE);
    }
  }

  /**
   * Refuses folder-by-folder access for a share of the owner's whole mailbox
   * (EXO-90816): recorded so, or, on a server that keeps whole-mailbox entries beside
   * per-folder ones, held so on the server. A folder entry adds to a whole-mailbox entry
   * and never narrows it, so a folder set to Reader or "not shared" there would be
   * reported done while the person still reads and changes it.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param capabilities the server's
   * @param delegation the owner's row
   * @param identifier the grantee as the server names them
   * @throws IllegalArgumentException {@code wholeMailbox} for such a share
   * @throws MailboxAclException when the server cannot be asked
   */
  private void requireFolderScoped(MailboxAclEngine engine,
                                   MailboxAclSession session,
                                   MailboxAclCapabilities capabilities,
                                   EmailDelegation delegation,
                                   String identifier) {
    if (delegation.grantsWholeMailbox() || capabilities.mailboxScope() && holdsWholeMailbox(engine, session, identifier)) {
      throw new IllegalArgumentException(WHOLE_MAILBOX_MESSAGE);
    }
  }

  /**
   * Whether the server holds the grantee's access on the owner's whole mailbox: the
   * entry INBOX's list gives them stands at {@link AclScope#MAILBOX} (EXO-90816). Read,
   * never guessed: a list that cannot be read fails the caller.
   *
   * @param engine the engine
   * @param session the owner's session
   * @param identifier the grantee as the server names them
   * @return true when their entry stands on the whole mailbox
   * @throws MailboxAclException when the list cannot be read
   */
  private static boolean holdsWholeMailbox(MailboxAclEngine engine, MailboxAclSession session, String identifier) {
    MailboxAce ace = aceOf(engine.listAcl(session, OWNER_INBOX), identifier);
    return ace != null && ace.scope() == AclScope.MAILBOX;
  }

  /**
   * The grantee as the owner's server names them: the identifier the grant was written
   * for, else the one the grantee's own setting resolves to now.
   *
   * @param delegation the owner's row
   * @param connector the owner's connector
   * @return the identifier
   * @throws IllegalArgumentException when the grantee can no longer be resolved
   */
  private String identifierOf(EmailDelegation delegation, EmailConnector connector) {
    return StringUtils.isNotBlank(delegation.getGranteeMailbox()) ? delegation.getGranteeMailbox()
                                                                  : resolveGranteeIdentifier(delegation.getGranteeId(), connector.getId());
  }

  /**
   * Drops the delegate's registered copy of one of the owner's folders -- and, when
   * asked, of every folder inside it -- with the mail mirrored under them, the moment the
   * owner's access to it goes (EXO-90556): without this, discovery's one grace walk would
   * keep the owner's mail readable in eXo after the server stopped showing it. The
   * delegate's name for the folder is the share's root plus the owner's name, as
   * discovery maps it; compared exactly, never with a LIKE. The delegated INBOX is never
   * dropped here: it is the share itself.
   *
   * @param delegation the share
   * @param ownerName the folder's full name on the owner's session
   * @param withDescendants whether the folders inside it go too
   * @param ownerNames every folder name of the owner's mailbox, when known -- see
   *          {@link #registeredNameOf}; null when not listed
   */
  void dropDelegatedFolderTree(EmailDelegation delegation, String ownerName, boolean withDescendants, Set<String> ownerNames) {
    List<EmailFolder> rows = granteeFolders(delegation);
    String delimiter = delimiterOf(rows);
    String shared = registeredNameOf(rows, delegation, ownerName, delimiter, ownerNames);
    if (shared == null) {
      return;
    }
    List<String> keys = new ArrayList<>();
    for (EmailFolder row : rows) {
      if (!MailFolderView.TYPE_DELEGATED.equals(row.getType()) || row.getRemoteName() == null) {
        continue;
      }
      if (row.getRemoteName().equals(shared) || (withDescendants && row.getRemoteName().startsWith(shared + delimiter))) {
        emailFolderStorage.deleteFolder(delegation.getGranteeId(), row.getId());
        keys.add(row.getKey());
      }
    }
    if (!keys.isEmpty() && eventPublisher != null) {
      eventPublisher.publishEvent(new DelegatedFoldersDroppedEvent(delegation.getGranteeId(), keys));
    }
  }

  /**
   * Narrows the delegate's recorded letters on their copy of one of the owner's folders
   * to what was just written there (EXO-90556): the letters they held, intersected with
   * the new ones -- never widened from the owner's side; only the server's answer to the
   * delegate widens them, at discovery.
   *
   * @param delegation the share
   * @param ownerName the folder's full name on the owner's session
   * @param written the letters just written, or the preset's
   * @param ownerNames every folder name of the owner's mailbox, when known -- see
   *          {@link #registeredNameOf}; null when not listed
   */
  void narrowDelegatedFolder(EmailDelegation delegation, String ownerName, MailboxRights written, Set<String> ownerNames) {
    if (StringUtils.isBlank(ownerName) || written == null) {
      return;
    }
    List<EmailFolder> rows = granteeFolders(delegation);
    String shared = registeredNameOf(rows, delegation, ownerName, delimiterOf(rows), ownerNames);
    if (shared == null) {
      return;
    }
    rows.stream()
        .filter(row -> MailFolderView.TYPE_DELEGATED.equals(row.getType()) && shared.equals(row.getRemoteName()))
        .findFirst()
        .ifPresent(row -> {
          MailboxRights current = folderRights(row, delegation);
          MailboxRights narrowed = current.intersect(written);
          if (!narrowed.equals(current) || row.getRightsCheckDate() == null) {
            emailFolderStorage.updateDelegatedRights(delegation.getGranteeId(),
                                                     row.getId(),
                                                     delegation.getId(),
                                                     row.getRole(),
                                                     narrowed.letters(),
                                                     new Date());
          }
        });
  }

  /**
   * The delegate's registered folders of a share in use, none otherwise.
   *
   * @param delegation the share
   * @return the rows, never null
   */
  private List<EmailFolder> granteeFolders(EmailDelegation delegation) {
    if (delegation == null || delegation.getId() == null || delegation.getStatus() != DelegationStatus.ACCEPTED
        || StringUtils.isBlank(delegation.getGranteeId()) || StringUtils.isBlank(delegation.getRemoteRoot())) {
      return List.of();
    }
    List<EmailFolder> rows = emailFolderStorage.getDelegatedFolders(delegation.getGranteeId(), delegation.getId());
    return rows == null ? List.of() : rows;
  }

  /**
   * The hierarchy delimiter of the delegate's copy of a share, as its INBOX row records
   * it; "/" when unknown.
   *
   * @param rows the delegate's rows of the share
   * @return the delimiter
   */
  private static String delimiterOf(List<EmailFolder> rows) {
    return rows.stream()
               .filter(row -> MailFolderView.TYPE_DELEGATED_INBOX.equals(row.getType()))
               .map(EmailFolder::getDelimiter)
               .filter(StringUtils::isNotEmpty)
               .findFirst()
               .orElse("/");
  }

  /**
   * The name the delegate's registered copy of one of the owner's folders goes by, read
   * from what discovery actually registered: the owner's name as it is under the share's
   * root when a copy (or a folder inside it) is registered at that name -- a Dovecot-style
   * shared namespace lists {@code INBOX/Sub} as {@code <root>/INBOX/Sub}. Only then the
   * name without its INBOX prefix, for a server that names the owner's folders under
   * INBOX and lists them under the root without it -- and only when the owner's listing
   * is known and holds no folder of that shorter name, which would be another folder of
   * hers: a top-level {@code Sub} beside {@code INBOX/Sub} is never taken for it. When
   * nothing can be named for sure, nothing is: the delegate's discovery drops the copy
   * at its next pass.
   *
   * @param rows the delegate's registered folders of the share
   * @param delegation the share
   * @param ownerName the folder's full name on the owner's session
   * @param delimiter the hierarchy delimiter
   * @param ownerNames every folder name of the owner's mailbox, null when not listed
   * @return the name, or null when none can be named for sure
   */
  private static String registeredNameOf(List<EmailFolder> rows,
                                         EmailDelegation delegation,
                                         String ownerName,
                                         String delimiter,
                                         Set<String> ownerNames) {
    if (delegation == null || StringUtils.isBlank(delegation.getRemoteRoot()) || StringUtils.isBlank(ownerName)) {
      return null;
    }
    String verbatim = StringUtils.removeEnd(delegation.getRemoteRoot(), delimiter) + delimiter + ownerName;
    boolean registered = rows.stream()
                             .map(EmailFolder::getRemoteName)
                             .anyMatch(name -> name != null && (name.equals(verbatim) || name.startsWith(verbatim + delimiter)));
    String withoutInbox = withoutInboxPrefix(ownerName, delimiter);
    if (registered || withoutInbox.equals(ownerName)) {
      return verbatim;
    }
    if (ownerNames == null || ownerNames.contains(withoutInbox)) {
      return null;
    }
    return sharedNameOf(delegation, ownerName, delimiter);
  }

  /**
   * The name one of the owner's folders goes by on the delegate's session: the share's
   * root, then the owner's name without its INBOX prefix -- the mapping discovery reads
   * roles by.
   *
   * @param delegation the share
   * @param ownerName the folder's full name on the owner's session
   * @param delimiter the hierarchy delimiter
   * @return the name, or null when the share has no root yet
   */
  private static String sharedNameOf(EmailDelegation delegation, String ownerName, String delimiter) {
    if (delegation == null || StringUtils.isBlank(delegation.getRemoteRoot()) || StringUtils.isBlank(ownerName)) {
      return null;
    }
    return StringUtils.removeEnd(delegation.getRemoteRoot(), delimiter) + delimiter + withoutInboxPrefix(ownerName, delimiter);
  }

  // ---------------------------------------------------------------------------------
  // The grantee's side
  // ---------------------------------------------------------------------------------

  /**
   * The mailboxes shared with the caller: eXo's rows, and -- when asked and when the
   * caller's own mailbox can be reached -- the Other Users namespace of the caller's
   * own session, so a share granted outside eXo gets an {@code AVAILABLE/SERVER} row
   * (owner mapped to an eXo user when one is connected with that identifier) and an
   * accepted share whose mailbox is no longer listed goes {@code GONE}. Proposed, never
   * auto-subscribed.
   * <p>
   * Discovery is best-effort: an unreachable or unsupported server leaves the rows as
   * they are, logged at DEBUG.
   *
   * @param granteeUsername the caller
   * @param discover whether to walk the server's namespace too
   * @return the rows, most recently changed first, never null
   */
  public List<EmailDelegation> getReceivedDelegations(String granteeUsername, boolean discover) {
    if (discover) {
      try {
        discoverShares(granteeUsername);
      } catch (IllegalAccessException | MailboxAclException e) {
        LOG.debug("Shared mailboxes of {} could not be discovered on the server: {}", granteeUsername, e.getMessage());
      }
    }
    return emailDelegationStorage.getReceived(granteeUsername);
  }

  /**
   * Accepts a share: on the caller's own session, performs the server's own acceptance
   * step where the engine says there is one (BlueMind's subscription, run as the
   * caller -- and run first, because the share may not be listed before it; plan,
   * sections 5.2 and 13.B.14; nothing at all on an IMAP engine, where "Accept" is
   * purely eXo-side), then finds the owner's mailbox under the Other Users namespace
   * and reads MYRIGHTS on its INBOX. The server's answer decides:
   * access confirmed, the row goes {@code ACCEPTED} with the path and the letters, and
   * the shared INBOX is registered as a {@code DELEGATED_INBOX} folder of the caller;
   * no access (revoked in between), the row goes {@code REVOKED} and the caller is told
   * so. A declined or available row is accepted the same way -- the MYRIGHTS check at
   * that moment is what decides, so a share the owner removed meanwhile is reported
   * honestly.
   * <p>
   * The folder is registered opted in: accepting is the delegate asking for the mailbox,
   * and the delegated sync (window cap, activity gate, no new-mail broadcast) mirrors it
   * from the next pass the delegate is in it. The custom-folder rotation never picks it
   * up, since its queries exclude delegated rows.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   * @throws IllegalAccessException when the caller has no connected mailbox on the
   *           row's preset
   * @throws IllegalArgumentException with a message code when the row is not in a state
   *           that can be accepted, or the caller reached the cap
   * @throws DelegationRevokedException when the server no longer grants the access
   * @throws MailboxAclException when the server cannot be asked
   */
  public EmailDelegation accept(String granteeUsername, long id) throws ObjectNotFoundException, IllegalAccessException {
    EmailDelegation delegation = asGrantee(granteeUsername, id);
    DelegationStatus status = delegation.getStatus();
    if (status != DelegationStatus.PENDING && status != DelegationStatus.DECLINED && status != DelegationStatus.AVAILABLE) {
      throw new IllegalArgumentException(NOT_ACCEPTABLE_MESSAGE);
    }
    if (emailDelegationStorage.count(granteeUsername, DelegationStatus.ACCEPTED) >= getMaxPerUser()) {
      throw new IllegalArgumentException(TOO_MANY_MESSAGE);
    }
    UserEmailSetting granteeSetting = connectedSetting(granteeUsername);
    EmailConnector connector = connectorOf(granteeSetting);
    if (!connector.getId().equals(delegation.getConnectorId())) {
      // Connected, but on another preset: this share lives on a server the caller's
      // session cannot reach.
      throw new IllegalAccessException(GRANTEE_NOT_CONNECTED_MESSAGE);
    }
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    SharedMailbox shared;
    MailboxRights rights;
    try (MailboxAclSession session = session(connector, granteeUsername, mailboxIdentifier(granteeSetting))) {
      MailboxAclCapabilities capabilities = engine.probe(session);
      requireSupported(capabilities);
      if (capabilities.subscriptionRequired()) {
        // A refused subscription is a failed accept with the server's code, not a
        // revocation: the row is left as it was.
        engine.subscribe(session, delegation.getOwnerMailbox());
      }
      shared = engine.findSharedMailbox(session, delegation.getOwnerMailbox());
      if (shared == null) {
        markRevoked(delegation, DelegationStatus.REVOKED);
        throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
      }
      try {
        rights = engine.myRights(session, shared.inboxName());
      } catch (MailboxAclException e) {
        if (!MailboxAclException.SERVER_REFUSED.equals(e.getCode())) {
          // A dropped connection, or a server that could not answer, is no refusal: the
          // row stays as it was and the caller is told the server was unreachable, as
          // refreshGranteeRights reads the same answer.
          throw e;
        }
        markRevoked(delegation, DelegationStatus.REVOKED);
        throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
      }
    }
    if (!rights.canRead()) {
      markRevoked(delegation, DelegationStatus.REVOKED);
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    // Only accept's own columns (EXO-90548): the row read above is as
    // old as the server calls, and an owner's Extend of this pending share may have
    // written its folder roles meanwhile. The server's own words are kept where the
    // owner's side recorded them -- MYRIGHTS answers letters on every engine.
    DelegationPreset preset = delegation.getOrigin() == DelegationOrigin.SERVER || delegation.getPreset() == null ? engine.presetOf(rights)
                                                                                                                 : null;
    EmailDelegation accepted = emailDelegationStorage.accept(granteeUsername,
                                                             id,
                                                             shared.remoteRoot(),
                                                             rights.letters(),
                                                             preset,
                                                             new Date());
    if (accepted == null) {
      // Moved on while the server was asked: accepted already by another request, or
      // revoked, gone or reopened by the owner.
      EmailDelegation current = asGrantee(granteeUsername, id);
      if (current.getStatus() == DelegationStatus.REVOKED || current.getStatus() == DelegationStatus.GONE) {
        throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
      }
      if (current.getStatus() != DelegationStatus.ACCEPTED) {
        throw new IllegalArgumentException(NOT_ACCEPTABLE_MESSAGE);
      }
      accepted = current;
    }
    delegation = accepted;
    registerDelegatedInbox(granteeUsername, delegation, shared);
    // The mailbox's other folders, at once: the delegate opens it now. Best-effort -- the
    // share stands on its INBOX, and the next periodic pass discovers them otherwise. The
    // rows it could drop here are only rows the delegate's own walk registered before
    // shared trees were kept out of it and that the delegate cannot read: their mirror
    // stays, unreachable behind the guard (no r), until a later discovery drops the row
    // or the share ends -- this service has no mail to delete.
    try (MailboxAclSession session = session(connector, granteeUsername, mailboxIdentifier(granteeSetting))) {
      discoverDelegatedFolders(granteeUsername, delegation, engine, session, true);
    } catch (RuntimeException e) {
      LOG.info("The folders of shared mailbox {} could not be discovered at accept; the next pass will", delegation.getOwnerMailbox());
      LOG.debug("Discovery at accept failed", e);
    }
    LOG.info("Mailbox delegation accepted: actor={} ownerMailbox={} remoteRoot={} rights={}",
             granteeUsername,
             delegation.getOwnerMailbox(),
             shared.remoteRoot(),
             rights.letters());
    publish(EmailDelegationEventType.ACCEPTED, granteeUsername, delegation);
    return delegation;
  }

  /**
   * Records the caller's "no" to a pending invitation. <b>The ACL on the server is not
   * touched</b>: the grant was the owner's consented action on the owner's session, and
   * removing it would mean eXo acting as the owner on the grantee's request thread --
   * the unattended identity switch the design refuses. The owner is told (through the
   * event) and has a one-click remove; the caller can accept later, and the MYRIGHTS
   * check of {@link #accept} decides then. A consent the owner gave the pending share to
   * write in her name goes with the "no" (EXO-90582): a later accept starts with none.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   * @throws IllegalArgumentException with a message code when the row is not pending
   */
  public EmailDelegation decline(String granteeUsername, long id) throws ObjectNotFoundException {
    EmailDelegation delegation = asGrantee(granteeUsername, id);
    if (delegation.getStatus() != DelegationStatus.PENDING) {
      throw new IllegalArgumentException(NOT_PENDING_MESSAGE);
    }
    delegation.setStatus(DelegationStatus.DECLINED);
    delegation.setRespondedDate(new Date());
    delegation = withoutSendMode(emailDelegationStorage.update(delegation));
    LOG.info("Mailbox delegation declined: actor={} ownerMailbox={} (the server ACL is left in place)",
             granteeUsername,
             delegation.getOwnerMailbox());
    publish(EmailDelegationEventType.DECLINED, granteeUsername, delegation);
    return delegation;
  }

  /**
   * Unsubscribes the caller from an accepted share. As with {@link #decline}, the ACL
   * stays: an eXo-granted share goes back to {@code DECLINED} (the owner still sees the
   * grantee and can remove them), a server-discovered one back to {@code AVAILABLE}.
   * The caller's registered folders of the mailbox are dropped. Where the server has a
   * subscription of its own (BlueMind), the engine withdraws it as the caller, best
   * effort: a refusal is logged and the eXo-side leave stands. On an IMAP engine the
   * hook is a no-op and no connection is opened.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   * @throws IllegalArgumentException with a message code when the row is not accepted
   */
  public EmailDelegation leave(String granteeUsername, long id) throws ObjectNotFoundException {
    EmailDelegation delegation = asGrantee(granteeUsername, id);
    if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
      throw new IllegalArgumentException(NOT_ACCEPTED_MESSAGE);
    }
    delegation = endShare(granteeUsername, delegation);
    unsubscribeBestEffort(granteeUsername, delegation);
    LOG.info("Mailbox delegation left: actor={} ownerMailbox={} (the server ACL is left in place)",
             granteeUsername,
             delegation.getOwnerMailbox());
    publish(EmailDelegationEventType.LEFT, granteeUsername, delegation);
    return delegation;
  }

  /**
   * Ends every share the caller is using, as a leave would, when the caller's own mailbox
   * is disconnected from eXo or bound to another account (decision 4): the
   * shared mailboxes were read with that account's credentials, and their folders and
   * mirrored mail are wiped with the account's own. Each goes back to what a leave leaves
   * -- DECLINED, or AVAILABLE for one discovered on the server -- so it can be taken up
   * again once a mailbox is connected, and its owner is told as for a leave. The ACLs on
   * the server are left in place, as for a leave. No server-side unsubscription: the
   * account that would make it is the one just disconnected.
   *
   * @param granteeUsername the user whose mailbox was disconnected or rebound
   */
  public void endReceivedShares(String granteeUsername) {
    if (StringUtils.isBlank(granteeUsername)) {
      return;
    }
    for (EmailDelegation delegation : emailDelegationStorage.getReceived(granteeUsername)) {
      if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
        continue;
      }
      EmailDelegation ended = endShare(granteeUsername, delegation);
      LOG.info("Mailbox delegation ended by a mailbox disconnect: grantee={} ownerMailbox={}",
               granteeUsername,
               ended.getOwnerMailbox());
      publish(EmailDelegationEventType.LEFT, granteeUsername, ended);
    }
  }

  /**
   * A leave's own write: the row back to DECLINED (AVAILABLE for a share discovered on
   * the server), answered now, the owner's consent to writing in her name taken off
   * (EXO-90582), and the caller's folders of the mailbox dropped first
   * (see {@link #revoke} for the window between the drop and the write).
   *
   * @param granteeUsername the grantee
   * @param delegation an accepted row
   * @return the row as it now stands
   */
  private EmailDelegation endShare(String granteeUsername, EmailDelegation delegation) {
    DelegationStatus status = delegation.getOrigin() == DelegationOrigin.SERVER ? DelegationStatus.AVAILABLE
                                                                                : DelegationStatus.DECLINED;
    // The folders first (see revoke): a drop that fails leaves the share in use.
    dropDelegatedFolders(granteeUsername, delegation.getId());
    // Only a leave's columns, on a row still in use: the status it returns to, the
    // answer's instant and the badge opt-out (a share taken up again must be chosen again
    // to count in the badge, as a new one is, plan 7.7). The row was read before the
    // server was asked to withdraw the subscription, and the owner's writes meanwhile
    // (the offered rights, the grantee's identifier) stand.
    EmailDelegation ended = emailDelegationStorage.endShare(granteeUsername, delegation.getId(), status);
    if (ended == null) {
      delegation.setStatus(status);
      delegation.setRespondedDate(new Date());
      delegation.setBadgeIncluded(false);
      return withoutSendMode(delegation);
    }
    return withoutSendMode(ended);
  }

  /**
   * The caller's per-delegation toggles: whether the shared INBOX counts in their badge,
   * whether new mail there notifies them. A null leaves a toggle as it is.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @param badgeIncluded the badge toggle, or null
   * @param notifyNewMail the notification toggle, or null
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   */
  public EmailDelegation updatePreferences(String granteeUsername,
                                           long id,
                                           Boolean badgeIncluded,
                                           Boolean notifyNewMail) throws ObjectNotFoundException {
    return updatePreferences(granteeUsername, id, badgeIncluded, notifyNewMail, null);
  }

  /**
   * The caller's per-delegation toggles, the search one included (EXO-90554): whether
   * the unified search returns this shared mailbox's mail, labelled with its owner. A
   * null leaves a toggle as it is. The search toggle is written on its own, so it never
   * carries the other two back to an earlier read.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @param badgeIncluded the badge toggle, or null
   * @param notifyNewMail the notification toggle, or null
   * @param searchIncluded the search toggle, or null
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   */
  public EmailDelegation updatePreferences(String granteeUsername,
                                           long id,
                                           Boolean badgeIncluded,
                                           Boolean notifyNewMail,
                                           Boolean searchIncluded) throws ObjectNotFoundException {
    EmailDelegation updated = updateBadgeAndNotify(granteeUsername, id, badgeIncluded, notifyNewMail);
    if (updated != null && searchIncluded != null && searchIncluded != updated.isSearchIncluded()) {
      updated = emailDelegationStorage.updateSearchIncluded(granteeUsername, id, searchIncluded);
    }
    return updated;
  }

  /**
   * The badge and notification toggles of {@link #updatePreferences}.
   *
   * @param granteeUsername the caller
   * @param id the delegation id
   * @param badgeIncluded the badge toggle, or null
   * @param notifyNewMail the notification toggle, or null
   * @return the row as it now stands
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   */
  private EmailDelegation updateBadgeAndNotify(String granteeUsername,
                                               long id,
                                               Boolean badgeIncluded,
                                               Boolean notifyNewMail) throws ObjectNotFoundException {
    EmailDelegation delegation = asGrantee(granteeUsername, id);
    if (badgeIncluded == null && notifyNewMail == null) {
      return delegation;
    }
    boolean badgeChanged = badgeIncluded != null && badgeIncluded != delegation.isBadgeIncluded();
    // The two toggles alone: a whole-row write from this read would put back a
    // status, a revoke date or rights the owner changed since -- a revoke made while
    // the grantee flipped their badge would come undone.
    EmailDelegation updated = emailDelegationStorage.updatePreferences(granteeUsername,
                                                                       id,
                                                                       badgeIncluded != null ? badgeIncluded : delegation.isBadgeIncluded(),
                                                                       notifyNewMail != null ? notifyNewMail : delegation.isNotifyNewMail());
    if (badgeChanged) {
      // The badge counts this shared inbox, or stops counting it (EXO-90546): whoever
      // shows the badge is told, after the commit, by the listener of this event.
      publish(EmailDelegationEventType.BADGE_PREFERENCE_CHANGED, granteeUsername, updated);
    }
    return updated;
  }

  /**
   * The cap on accepted shares per grantee -- see {@link #MAX_PER_USER_PROPERTY}. A
   * misconfigured value falls back to the default.
   *
   * @return the cap, at least one
   */
  public int getMaxPerUser() {
    String value = System.getProperty(MAX_PER_USER_PROPERTY);
    if (StringUtils.isBlank(value)) {
      return DEFAULT_MAX_PER_USER;
    }
    try {
      int parsed = Integer.parseInt(value.trim());
      return parsed > 0 ? parsed : DEFAULT_MAX_PER_USER;
    } catch (NumberFormatException e) {
      return DEFAULT_MAX_PER_USER;
    }
  }

  /**
   * The shared mailboxes the caller can switch to from the mail drawer's header
   * (delegation plan 7.3): every ACCEPTED share whose INBOX is registered, with the
   * folder key it is listed under, the rights last granted, and the unread count of that
   * INBOX in the caller's mirror.
   * <p>
   * Read from eXo's rows alone, with no connection to the mail server: the switcher is
   * drawn every time the drawer opens, and the rights it shows are the ones every write
   * guard checks against ({@link #checkRight}), refreshed by the sync, so the chrome and
   * the guard read the same letters. A share without a registered INBOX (accepted, then
   * purged by the reconciler) is left out rather than offered with nothing to open.
   * <p>
   * Scoped to the caller by construction: only rows whose grantee is the caller, and
   * only folder rows the caller owns.
   * <p>
   * Each entry says in which shapes the caller can write mail in the owner's name now
   * (EXO-90582): the owner's consent, narrowed to what the connector declares, none once
   * the server refused one -- from the row and the properties alone, as the rest is.
   *
   * @param granteeUsername the caller
   * @return the entries, most recently changed share first, never null
   */
  public List<SharedMailboxEntry> getSharedMailboxes(String granteeUsername) {
    if (StringUtils.isBlank(granteeUsername)) {
      return List.of();
    }
    List<EmailDelegation> accepted = emailDelegationStorage.getReceived(granteeUsername)
                                                           .stream()
                                                           .filter(delegation -> delegation.getStatus() == DelegationStatus.ACCEPTED)
                                                           .toList();
    if (accepted.isEmpty()) {
      return List.of();
    }
    FolderMessageCounts counts = emailBoxStorage.getFolderCounts(granteeUsername);
    Map<String, Integer> unreadCounts = counts == null || counts.getUnreadCounts() == null ? Map.of()
                                                                                           : counts.getUnreadCounts();
    // Read once for the whole list: the switcher is drawn every time
    // the drawer opens.
    boolean sentCopyEnabled = isSentCopyEnabled();
    // What each connector declares, read once per connector for the whole list
    // (EXO-90582): no server session, the switcher is drawn every time.
    Map<Long, Set<SendMode>> declared = new HashMap<>();
    List<SharedMailboxEntry> entries = new ArrayList<>();
    for (EmailDelegation delegation : accepted) {
      List<EmailFolder> folders = emailFolderStorage.getDelegatedFolders(granteeUsername, delegation.getId());
      EmailFolder inbox = folders.stream()
                                 .filter(folder -> MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType()))
                                 .findFirst()
                                 .orElse(null);
      if (inbox == null) {
        continue;
      }
      entries.add(new SharedMailboxEntry(delegation.getId(),
                                         delegation.getOwnerId(),
                                         ownerFullName(delegation),
                                         delegation.getOwnerMailbox(),
                                         delegation.getPreset(),
                                         delegation.getRights(),
                                         delegation.getAffordances(),
                                         inbox.getKey(),
                                         unreadCounts.getOrDefault(inbox.getKey(), 0),
                                         otherFolders(folders, delegation),
                                         // What an Extend can change: a share
                                         // eXo wrote before folders were shared. One made in the
                                         // mail server's interface records no roles either, and
                                         // may well cover its Trash.
                                         delegation.isInboxOnly() && delegation.getOrigin() == DelegationOrigin.EXO,
                                         sentCopyEnabled && sentCopyOf(folders, delegation),
                                         SendMode.usable(delegation.getSendMode(),
                                                         delegation.getSendRefusedDate(),
                                                         delegation.getSendRefusedMode(),
                                                         declared.computeIfAbsent(delegation.getConnectorId(), SendMode::declaredFor)),
                                         delegation.getSendRefusedDate(),
                                         refusedModeOf(delegation)));
    }
    return entries;
  }

  /**
   * The shape a share's last refusal blocks from, as the delegate's band names it
   * (EXO-90626): {@link SendMode#AS} when only writing as the owner was refused,
   * {@link SendMode#ON_BEHALF} when both are -- a refusal on her behalf, or one recorded
   * before the shape was -- and null when her server refused nothing since she set the
   * consent.
   *
   * @param delegation the share
   * @return the refused shape, or null
   */
  private static SendMode refusedModeOf(EmailDelegation delegation) {
    if (delegation.getSendRefusedDate() == null) {
      return null;
    }
    return delegation.getSendRefusedMode() == SendMode.AS ? SendMode.AS : SendMode.ON_BEHALF;
  }

  /**
   * A shared mailbox's folders besides INBOX, for the switcher and the folder tree: the
   * ones the last discovery still listed, roles first in their usual order, then by
   * name; each with the controls the delegate's letters on it unlock, and its place in
   * the owner's tree (EXO-90839).
   *
   * @param folders the share's registered folders
   * @param delegation the share
   * @return the folders, never null
   */
  private List<SharedMailboxFolder> otherFolders(List<EmailFolder> folders, EmailDelegation delegation) {
    return folders.stream()
                  .filter(folder -> MailFolderView.TYPE_DELEGATED.equals(folder.getType()))
                  .filter(folder -> !folder.isMissing())
                  .sorted(Comparator.comparing((EmailFolder folder) -> folder.getRole() == null ? Integer.MAX_VALUE : folder.getRole().ordinal())
                                    .thenComparing(EmailFolder::getDisplayName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                  .map(folder -> {
                    MailboxRights rights = folderRights(folder, delegation);
                    return new SharedMailboxFolder(folder.getKey(),
                                                   folder.getRole(),
                                                   folder.getDisplayName(),
                                                   rights.letters(),
                                                   rights.affordances(),
                                                   rights.canRead(),
                                                   ownerPathOf(folder, delegation),
                                                   StringUtils.defaultIfEmpty(folder.getDelimiter(), null));
                  })
                  .toList();
  }

  /**
   * A shared folder's full name in the owner's mailbox: its full name as the delegate
   * sees it, without the share's root ({@code Shared Folders/alice/}) the delegate's
   * server lists it under -- the path the delegate's folder tree nests by, with the
   * owner's delimiter. A folder not under that root, or on a flat namespace, is given by
   * its name alone.
   *
   * @param folder the delegate's row of the shared folder
   * @param delegation the share
   * @return the path, never null
   */
  static String ownerPathOf(EmailFolder folder, EmailDelegation delegation) {
    String name = folder.getRemoteName();
    String delimiter = folder.getDelimiter();
    String fallback = StringUtils.defaultString(folder.getDisplayName(), StringUtils.defaultString(name));
    if (StringUtils.isBlank(name) || StringUtils.isEmpty(delimiter) || StringUtils.isBlank(delegation.getRemoteRoot())) {
      return fallback;
    }
    String rootPrefix = StringUtils.removeEnd(delegation.getRemoteRoot(), delimiter) + delimiter;
    return name.startsWith(rootPrefix) && name.length() > rootPrefix.length() ? name.substring(rootPrefix.length()) : fallback;
  }

  /**
   * The delegate's letters on one folder of a share: the folder's own, as discovery read
   * them, for a folder beside INBOX (EXO-90548); the share's for its INBOX -- re-read
   * every periodic pass -- and for a row discovery has not read yet, which knows no
   * better. Either way as eXo acts on them for a delegate: without a {@code w} that is
   * only Stalwart's coupling of a Reader's {@code s} ({@link MailboxRights#withoutCoupledWrite()}).
   *
   * @param folder the delegated folder
   * @param delegation its share
   * @return the letters, never null
   */
  private static MailboxRights folderRights(EmailFolder folder, EmailDelegation delegation) {
    // "Discovery has read this folder" is its stamp, not its letters: no letter at all is
    // stored as an empty string, which Oracle reads back as null.
    if (folder != null && MailFolderView.TYPE_DELEGATED.equals(folder.getType()) && folder.getRightsCheckDate() != null) {
      return MailboxRights.of(StringUtils.defaultString(folder.getRights())).withoutCoupledWrite();
    }
    return delegation.getMailboxRights().withoutCoupledWrite();
  }

  /**
   * The same letters as {@link #folderRights(EmailFolder, EmailDelegation)}, from a
   * share's letters as a switcher entry carries them (EXO-90555), for a caller that holds
   * the entry rather than the row.
   *
   * @param folder the delegated folder
   * @param shareLetters the share's letters
   * @return the letters, never null
   */
  private static MailboxRights folderRights(EmailFolder folder, String shareLetters) {
    if (folder != null && MailFolderView.TYPE_DELEGATED.equals(folder.getType()) && folder.getRightsCheckDate() != null) {
      return MailboxRights.of(StringUtils.defaultString(folder.getRights())).withoutCoupledWrite();
    }
    return MailboxRights.of(StringUtils.defaultString(shareLetters)).withoutCoupledWrite();
  }

  /**
   * The name the switcher and the identity cue show for a share's owner: the eXo
   * profile's full name when the owner is a known user, the mailbox address otherwise. A
   * profile that cannot be read falls back to the address rather than failing the list.
   *
   * @param delegation the share
   * @return the name, never null
   */
  private String ownerFullName(EmailDelegation delegation) {
    return fullNameOf(delegation.getOwnerId(), delegation.getOwnerMailbox());
  }

  // ---------------------------------------------------------------------------------
  // The delegated branch of the sync, and the rights it is gated on
  // ---------------------------------------------------------------------------------

  /**
   * Where every mailbox somebody shared with the caller sits in the caller's own folder
   * listing on one server -- the {@code REMOTE_ROOT} of each of their rows on that
   * connector, whatever its status (EXO-90548). The caller's folder walk and their Trash
   * and Archive finders leave these trees out, beside the namespaces the server
   * advertises: on a server whose namespace is not advertised or cannot be read, and
   * whose shared root has no INBOX child -- Dovecot's {@code shared/<owner>}, which holds
   * the owner's INBOX mail itself, when NAMESPACE fails -- no shape reveals it and only
   * the row does. Any status, because a declined or left share is still listed by the
   * server; one connector only, because another server's paths mean nothing in this
   * listing and could match one of the caller's own folders there. Read from eXo's rows,
   * no mail server.
   *
   * @param username the caller
   * @param connectorId the connector preset of the listing
   * @return the roots, possibly empty, never null
   */
  public Set<String> getSharedMailboxRoots(String username, Long connectorId) {
    if (StringUtils.isBlank(username) || connectorId == null) {
      return Set.of();
    }
    Set<String> roots = new HashSet<>();
    for (EmailDelegation delegation : emailDelegationStorage.getReceived(username)) {
      if (connectorId.equals(delegation.getConnectorId()) && StringUtils.isNotBlank(delegation.getRemoteRoot())) {
        roots.add(delegation.getRemoteRoot());
      }
    }
    return roots;
  }

  /**
   * The folder keys of every mailbox somebody shared with the caller -- what the
   * caller's own reads leave out (EXO-90557): their search, their conversations, their
   * list's thread counts. Read from eXo's rows, no mail server.
   *
   * @param username the caller
   * @return the {@code CUSTOM:<id>} keys, possibly empty, never null
   */
  public List<String> getDelegatedFolderKeys(String username) {
    if (StringUtils.isBlank(username)) {
      return List.of();
    }
    // Every folder registered under a share, whatever the share's status: leaving,
    // declining and revoking drop them, and a drop that failed must not hand a mirror
    // back to the caller's own search, conversations and counts.
    return emailFolderStorage.getDelegatedFolders(username).stream().map(EmailFolder::getKey).toList();
  }

  /**
   * The folders of the mailboxes shared with the caller as the unified search needs them
   * (EXO-90554, PO decision Q-6), in one pass over the caller's shares: every folder of
   * an ACCEPTED share -- what the read of the caller's own mail leaves out, as
   * {@link #getDelegatedFolderKeys} does -- and, among them, the ones the search reads,
   * each with whose mailbox it is. A folder is searched when its share's search toggle
   * is on, the last discovery still listed it, the caller may read it, and it is not the
   * owner's Trash or Spam -- the folders the caller's own search leaves out of their own
   * mailbox ({@link MailFolder#HIDDEN_FOLDERS}), for the same reason: a hit says nothing
   * of the bin it came out of. Read from eXo's rows, no mail server; the owner's name is
   * resolved once per share, never per folder or per hit.
   *
   * @param username the caller
   * @return the folders, never null
   */
  public SharedMailboxSearchFolders getSharedMailboxSearchFolders(String username) {
    if (StringUtils.isBlank(username)) {
      return SharedMailboxSearchFolders.NONE;
    }
    List<String> sharedKeys = new ArrayList<>();
    Map<String, SharedMailboxSearchScope> searchable = new HashMap<>();
    for (EmailDelegation delegation : emailDelegationStorage.getReceived(username)) {
      // Only a share in use has folders: leaving, declining and revoking drop them.
      if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
        continue;
      }
      List<EmailFolder> folders = emailFolderStorage.getDelegatedFolders(username, delegation.getId());
      folders.forEach(folder -> sharedKeys.add(folder.getKey()));
      if (!delegation.isSearchIncluded()) {
        continue;
      }
      List<EmailFolder> searched = folders.stream().filter(folder -> isSearchableSharedFolder(folder, delegation)).toList();
      if (!searched.isEmpty()) {
        SharedMailboxSearchScope scope = new SharedMailboxSearchScope(delegation.getId(), ownerFullName(delegation));
        searched.forEach(folder -> searchable.put(folder.getKey(), scope));
      }
    }
    return new SharedMailboxSearchFolders(sharedKeys, searchable);
  }

  /**
   * Whether the mail drawer's own search box may search a folder of a mailbox shared
   * with the caller (EXO-90590) -- the folder the drawer shows, by the rule the unified
   * search applies to that share's folders ({@link #getSharedMailboxSearchFolders}): the
   * last discovery still listed it, the caller may read it, and it is not the owner's
   * Trash or Spam. The share's search toggle does not apply: it opts the mailbox out of
   * the platform's search results, not out of a search the caller runs inside the
   * mailbox they opened, which the caller's own mailbox never lets them switch off either.
   * <p>
   * The key is the client's and is trusted for nothing: the folder row is read by
   * {@code (id, userId)} and its share by {@code (id, granteeId)}, so a key of another
   * user's folder, of the caller's own mailbox or of nothing at all answers false, as a
   * folder of another share of the caller's answers for that share and no other.
   *
   * @param username the caller
   * @param folderKey the folder key the drawer searches, {@code CUSTOM:<id>}
   * @return true when that folder of a share of the caller's may be searched
   * @throws DelegationRevokedException when the folder's share is no longer accepted
   */
  public boolean isSearchableSharedFolder(String username, String folderKey) {
    EmailFolder folder = delegatedFolderOf(username, folderKey);
    EmailDelegation delegation = folder == null ? null : emailDelegationStorage.getAsGrantee(username, folder.getDelegationId());
    if (delegation == null) {
      return false;
    }
    if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    return isSearchableSharedFolder(folder, delegation);
  }

  /**
   * The one rule of what a search reads in a mailbox shared with the caller, for the
   * unified search and the mail drawer's search box alike: a folder the last discovery
   * still listed, that the caller may read, and that is not the owner's Trash or Spam --
   * the folders the caller's own search leaves out of their own mailbox
   * ({@link MailFolder#HIDDEN_FOLDERS}), for the same reason: a hit says nothing of the
   * bin it came out of.
   *
   * @param folder a registered folder of the share
   * @param delegation the share, accepted
   * @return true when a search reads that folder
   */
  private static boolean isSearchableSharedFolder(EmailFolder folder, EmailDelegation delegation) {
    return !folder.isMissing()
        && folder.getRole() != FolderRole.TRASH
        && folder.getRole() != FolderRole.JUNK
        && folderRights(folder, delegation).canRead();
  }

  /**
   * The folder keys of one mailbox shared with the caller.
   *
   * @param username the caller
   * @param delegationId the share
   * @return the keys, possibly empty, never null
   */
  public List<String> getMailboxFolderKeys(String username, long delegationId) {
    return emailFolderStorage.getDelegatedFolders(username, delegationId).stream().map(EmailFolder::getKey).toList();
  }

  /**
   * Re-reads what the server lets the caller do in a mailbox shared with them, on the
   * caller's own session -- the connection their sync already holds -- at the start of
   * each pass over it (EXO-90557). The stored rights are what every control and every
   * write guard reads, and until now they were set at accept and never re-read: a share
   * the owner narrowed, widened or removed on the server went on answering with what it
   * was.
   * <p>
   * MYRIGHTS on the shared INBOX decides: no read right, or a refusal, and the share is
   * revoked (its folders dropped, the badge told); otherwise changed letters are
   * recorded, with the preset they read as, and a move of the right to keep read state
   * announced ({@link EmailDelegationEventType#RIGHTS_CHANGED}). An unchanged answer
   * writes nothing.
   *
   * @param granteeUsername the caller
   * @param delegation an accepted share of the caller's
   * @param store the caller's own connected store
   * @return the share as it now stands, null when it was revoked
   */
  public EmailDelegation refreshGranteeRights(String granteeUsername, EmailDelegation delegation, Store store) {
    EmailFolder inbox = emailFolderStorage.getDelegatedFolders(granteeUsername, delegation.getId())
                                          .stream()
                                          .filter(folder -> MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType()))
                                          .findFirst()
                                          .orElse(null);
    if (inbox == null) {
      return delegation;
    }
    EmailConnector connector = emailConnectorService.getEmailConnector(delegation.getConnectorId());
    if (connector == null) {
      return delegation;
    }
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    // The sync's own store, not closed here: the session only borrows it.
    MailboxAclSession session = new MailboxAclSession(connector, granteeUsername, delegation.getGranteeMailbox(), () -> store, null);
    MailboxRights rights;
    try {
      rights = engine.myRights(session, inbox.getRemoteName());
    } catch (MailboxAclException e) {
      if (!MailboxAclException.SERVER_REFUSED.equals(e.getCode())) {
        LOG.debug("The rights of {} on shared mailbox {} could not be read; kept as they were",
                  granteeUsername,
                  delegation.getOwnerMailbox(),
                  e);
        return delegation;
      }
      rights = MailboxRights.NONE;
    }
    if (!rights.canRead()) {
      // Re-read, like the rights update below: a leave or a revoke made during the pass
      // stands as it is, and is not announced twice.
      EmailDelegation current = emailDelegationStorage.getAsGrantee(granteeUsername, delegation.getId());
      if (current != null && current.getStatus() == DelegationStatus.ACCEPTED) {
        LOG.info("Mailbox delegation found withdrawn: grantee={} ownerMailbox={}", granteeUsername, delegation.getOwnerMailbox());
        markRevoked(current, DelegationStatus.REVOKED);
      }
      return null;
    }
    if (rights.letters().equals(delegation.getRights())) {
      return delegation;
    }
    // Re-read before writing: the row given was read at the start of the pass, and the
    // storage writes every column back -- a badge or notification choice, an activity
    // stamp or an owner's revoke made since would otherwise be undone.
    EmailDelegation current = emailDelegationStorage.getAsGrantee(granteeUsername, delegation.getId());
    if (current == null || current.getStatus() != DelegationStatus.ACCEPTED) {
      return null;
    }
    boolean keptSeen = current.getMailboxRights().canKeepSeen();
    current.setRights(rights.letters());
    current.setPreset(engine.presetOf(rights));
    current.setLastRightsCheckDate(new Date());
    EmailDelegation updated = emailDelegationStorage.update(current);
    if (keptSeen != rights.canKeepSeen()) {
      publish(EmailDelegationEventType.RIGHTS_CHANGED, null, updated);
    }
    return updated;
  }

  /**
   * The periodic pass's discovery of a shared mailbox's folders (EXO-90548), on the
   * delegate's own store, borrowed and not closed: at most every
   * {@link #DISCOVERY_INTERVAL_MS} per share. See
   * {@link #discoverDelegatedFolders(String, EmailDelegation, MailboxAclEngine, MailboxAclSession, boolean)}.
   *
   * @param granteeUsername the delegate
   * @param delegation an accepted share
   * @param store the delegate's connected store
   * @return the rows whose mirrored mail the caller must delete, never null
   */
  public List<EmailFolder> discoverDelegatedFoldersIfDue(String granteeUsername, EmailDelegation delegation, Store store) {
    EmailConnector connector = delegation == null || delegation.getConnectorId() == null ? null
                                                                                         : emailConnectorService.getEmailConnector(delegation.getConnectorId());
    if (connector == null) {
      return List.of();
    }
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    MailboxAclSession session = new MailboxAclSession(connector, granteeUsername, delegation.getGranteeMailbox(), () -> store, null);
    try {
      return discoverDelegatedFolders(granteeUsername, delegation, engine, session, false);
    } catch (MailboxAclException e) {
      LOG.debug("The folders of shared mailbox {} could not be discovered ({}); kept as they were",
                delegation.getOwnerMailbox(),
                e.getCode());
      if (MailboxAclException.SERVER_REFUSED.equals(e.getCode())) {
        // A refusal is an answer: asked again in a quarter-hour, not every pass.
        stampDiscovery(granteeUsername, delegation);
      }
      return List.of();
    }
  }

  /**
   * Stamps a share's INBOX row as discovered now, which is what the discovery's
   * throttle reads.
   *
   * @param granteeUsername the delegate
   * @param delegation the share
   */
  private void stampDiscovery(String granteeUsername, EmailDelegation delegation) {
    emailFolderStorage.getDelegatedFolders(granteeUsername, delegation.getId())
                      .stream()
                      .filter(folder -> MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType()))
                      .findFirst()
                      .ifPresent(inbox -> emailFolderStorage.updateDelegatedRights(granteeUsername,
                                                                                   inbox.getId(),
                                                                                   delegation.getId(),
                                                                                   null,
                                                                                   delegation.getRights(),
                                                                                   new Date()));
  }

  /**
   * Discovers the folders of a shared mailbox on the delegate's session and registers
   * them as the delegate's view of it (EXO-90548, plan S1.4): every folder the server
   * lists under the share's root, with its role in the owner's mailbox and the
   * delegate's own MYRIGHTS letters on it.
   * <ul>
   * <li><b>Role</b>: the owner's role-to-folder map the grant recorded on the owner's
   * session first -- a delegate may be shown no special-use attribute at all (Dovecot)
   * -- then the attribute the delegate's listing shows, then the usual name of a direct
   * child of the root. One folder per role.</li>
   * <li><b>Letters</b>: a folder listed without {@code r} is registered greyed and never
   * synced; one the server refuses MYRIGHTS on reads as no right.</li>
   * <li><b>Cap</b>: {@link #MAX_FOLDERS_PROPERTY}, roles first, then by name.</li>
   * <li><b>Reconciliation</b>, as for the user's own folders: a folder listed again is
   * un-missed; one not listed is marked missing, then dropped at the next discovery that
   * still does not list it -- one grace walk, for an owner's rename, which a delegate's
   * listing may not show until the owner shares the renamed folder again (Dovecot).</li>
   * <li><b>Adoption</b>: a row the delegate's own walk registered at the same name
   * before EXO-90548 kept shared trees out of it is taken into the share, not
   * duplicated (plan R-b).</li>
   * </ul>
   * The delegated INBOX row is stamped with the delegate's letters and the discovery's
   * time, which is what the quarter-hour throttle reads.
   *
   * @param granteeUsername the delegate
   * @param delegation an accepted share
   * @param engine the engine
   * @param session the delegate's session
   * @param force whether to run inside the throttle
   * @return the rows dropped or no longer readable, whose mirrored mail the caller must
   *         delete; never null
   * @throws MailboxAclException when the server cannot be reached; nothing is changed then
   */
  List<EmailFolder> discoverDelegatedFolders(String granteeUsername,
                                             EmailDelegation delegation,
                                             MailboxAclEngine engine,
                                             MailboxAclSession session,
                                             boolean force) {
    if (delegation == null || delegation.getId() == null || delegation.getStatus() != DelegationStatus.ACCEPTED
        || StringUtils.isBlank(delegation.getRemoteRoot())) {
      return List.of();
    }
    List<EmailFolder> registered = emailFolderStorage.getDelegatedFolders(granteeUsername, delegation.getId());
    EmailFolder inbox = registered.stream().filter(folder -> MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType())).findFirst().orElse(null);
    if (inbox == null) {
      return List.of();
    }
    Date now = new Date();
    if (!force && inbox.getRightsCheckDate() != null && now.getTime() - inbox.getRightsCheckDate().getTime() < DISCOVERY_INTERVAL_MS) {
      return List.of();
    }
    String delimiter = StringUtils.defaultIfEmpty(inbox.getDelimiter(), "/");
    List<DiscoveredFolder> listed = new ArrayList<>(engine.listFoldersUnder(session, delegation.getRemoteRoot(), delimiter)
                                                          .stream()
                                                          .filter(DiscoveredFolder::selectable)
                                                          .filter(folder -> !folder.fullName().equals(inbox.getRemoteName()))
                                                          .toList());
    Map<String, FolderRole> roles = rolesOf(listed, delegation, delimiter);
    listed.sort(Comparator.comparing((DiscoveredFolder folder) -> roles.containsKey(folder.fullName()) ? roles.get(folder.fullName()).ordinal() : Integer.MAX_VALUE)
                          .thenComparing(DiscoveredFolder::fullName));
    int cap = getMaxFolders();
    if (listed.size() > cap) {
      LOG.info("Shared mailbox {} lists {} folders; the first {} are shown", delegation.getOwnerMailbox(), listed.size(), cap);
      listed = new ArrayList<>(listed.subList(0, cap));
    }
    Map<String, MailboxRights> rights = new HashMap<>();
    for (DiscoveredFolder folder : listed) {
      rights.put(folder.fullName(), rightsOf(engine, session, folder.fullName()));
    }

    Map<String, EmailFolder> byName = new HashMap<>();
    registered.forEach(folder -> byName.put(folder.getRemoteName(), folder));
    List<EmailFolder> purged = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (DiscoveredFolder folder : listed) {
      seen.add(folder.fullName());
      MailboxRights letters = rights.get(folder.fullName());
      FolderRole role = roles.get(folder.fullName());
      EmailFolder row = byName.get(folder.fullName());
      if (row == null) {
        row = adoptOrCreate(granteeUsername, delegation, folder, now);
      } else {
        emailFolderStorage.markSeen(granteeUsername, row.getId(), folder.displayName(), folder.delimiter(), now);
      }
      if (row == null) {
        continue;
      }
      emailFolderStorage.updateDelegatedRights(granteeUsername, row.getId(), delegation.getId(), role, letters.letters(), now);
      if (letters.canRead() && !row.isSyncEnabled()) {
        emailFolderStorage.updateSyncEnabled(granteeUsername, row.getId(), true, now);
      } else if (!letters.canRead() && row.isSyncEnabled()) {
        emailFolderStorage.updateSyncEnabled(granteeUsername, row.getId(), false, now);
        purged.add(row);
      }
    }
    for (EmailFolder row : registered) {
      if (row == inbox || seen.contains(row.getRemoteName())) {
        continue;
      }
      if (row.isMissing()) {
        emailFolderStorage.deleteFolder(granteeUsername, row.getId());
        purged.add(row);
      } else {
        emailFolderStorage.markMissing(granteeUsername, row.getId());
      }
    }
    emailFolderStorage.updateDelegatedRights(granteeUsername, inbox.getId(), delegation.getId(), null, delegation.getRights(), now);
    return purged;
  }

  /**
   * Each listed folder's role in the owner's mailbox: the owner's own map first (read
   * on the owner's session at the grant), then the special-use attribute the delegate's
   * listing shows, then the usual English name of a direct child of the root. One
   * folder per role; Drafts is recognised but was never granted by eXo.
   *
   * @param listed the folders under the root
   * @param delegation the share
   * @param delimiter the hierarchy delimiter
   * @return the role of each folder that has one, by full name
   */
  private Map<String, FolderRole> rolesOf(List<DiscoveredFolder> listed, EmailDelegation delegation, String delimiter) {
    Map<String, FolderRole> roles = new HashMap<>();
    Set<FolderRole> taken = EnumSet.noneOf(FolderRole.class);
    String rootPrefix = StringUtils.removeEnd(delegation.getRemoteRoot(), delimiter) + delimiter;
    Map<FolderRole, String> owner = delegation.getOwnerRoleFolders() == null ? Map.of() : delegation.getOwnerRoleFolders();
    owner.forEach((role, ownerName) -> {
      String shared = sharedNameOf(delegation, ownerName, delimiter);
      listed.stream().filter(folder -> folder.fullName().equals(shared)).findFirst().ifPresent(folder -> {
        roles.put(folder.fullName(), role);
        taken.add(role);
      });
    });
    for (DiscoveredFolder folder : listed) {
      if (roles.containsKey(folder.fullName())) {
        continue;
      }
      FolderRole role = folder.attributes() == null ? null
                                                    : folder.attributes().stream().map(FolderRole::ofAttribute).filter(r -> r != null).findFirst().orElse(null);
      String below = folder.fullName().startsWith(rootPrefix) ? folder.fullName().substring(rootPrefix.length()) : folder.fullName();
      if (role == null) {
        // The path below the root, whole: only a direct child can be named "Trash".
        role = FolderRole.ofUsualName(below);
      }
      if (role != null && taken.add(role)) {
        roles.put(folder.fullName(), role);
      }
    }
    return roles;
  }

  /**
   * An owner's folder name as it appears under the shared root: a server that names the
   * owner's folders under INBOX ({@code INBOX.Sent}) lists them under the owner's root
   * without it.
   *
   * @param ownerName the name on the owner's session
   * @param delimiter the hierarchy delimiter
   * @return the name relative to the owner's root
   */
  private static String withoutInboxPrefix(String ownerName, String delimiter) {
    String prefix = MailFolder.INBOX + delimiter;
    return ownerName != null && ownerName.regionMatches(true, 0, prefix, 0, prefix.length()) ? ownerName.substring(prefix.length())
                                                                                             : StringUtils.defaultString(ownerName);
  }

  /**
   * The delegate's letters on one folder. A refusal of MYRIGHTS on a listed folder reads
   * as no right; a lost connection stops the discovery.
   *
   * @param engine the engine
   * @param session the delegate's session
   * @param mailbox the folder's full name
   * @return the letters
   * @throws MailboxAclException when the server cannot be reached
   */
  private MailboxRights rightsOf(MailboxAclEngine engine, MailboxAclSession session, String mailbox) {
    try {
      return engine.myRights(session, mailbox);
    } catch (MailboxAclException e) {
      if (MailboxAclException.UNREACHABLE.equals(e.getCode())) {
        throw e;
      }
      return MailboxRights.NONE;
    }
  }

  /**
   * The row of a folder discovery lists for the first time: the delegate's own row of
   * that name adopted into the share when their walk registered one before EXO-90548 kept
   * shared trees out, a new row otherwise (opt-in off; discovery then opts in a readable
   * folder).
   *
   * @param granteeUsername the delegate
   * @param delegation the share
   * @param folder the listed folder
   * @param now the sighting time
   * @return the row, or null when it could not be written
   */
  private EmailFolder adoptOrCreate(String granteeUsername, EmailDelegation delegation, DiscoveredFolder folder, Date now) {
    EmailFolder own = emailFolderStorage.getFolderByRemoteName(granteeUsername, folder.fullName());
    if (own != null) {
      if (own.getDelegationId() != null && !own.getDelegationId().equals(delegation.getId())) {
        // Another share's row at the same name: not this discovery's to take.
        return null;
      }
      emailFolderStorage.adoptAsDelegated(granteeUsername, own.getId(), delegation.getId(), MailFolderView.TYPE_DELEGATED);
      // The delegate's own walk, which now leaves shared trees out, may have marked it
      // missing: it is listed right now.
      emailFolderStorage.markSeen(granteeUsername, own.getId(), folder.displayName(), folder.delimiter(), now);
      return emailFolderStorage.getFolder(granteeUsername, own.getId());
    }
    EmailFolder created = new EmailFolder();
    created.setUserId(granteeUsername);
    created.setRemoteName(folder.fullName());
    created.setDisplayName(folder.displayName());
    created.setDelimiter(folder.delimiter());
    created.setType(MailFolderView.TYPE_DELEGATED);
    created.setDelegationId(delegation.getId());
    created.setDiscoveredDate(now);
    created.setLastSeenDate(now);
    try {
      return emailFolderStorage.createFolder(created);
    } catch (RuntimeException e) {
      LOG.debug("Folder '{}' of shared mailbox {} could not be registered", folder.fullName(), delegation.getOwnerMailbox(), e);
      return null;
    }
  }

  /**
   * The cap on registered folders per shared mailbox -- see {@link #MAX_FOLDERS_PROPERTY}.
   * A misconfigured value falls back to the default.
   *
   * @return the cap, at least one
   */
  public int getMaxFolders() {
    String value = System.getProperty(MAX_FOLDERS_PROPERTY);
    if (StringUtils.isBlank(value)) {
      return DEFAULT_MAX_FOLDERS;
    }
    try {
      int parsed = Integer.parseInt(value.trim());
      return parsed > 0 ? parsed : DEFAULT_MAX_FOLDERS;
    } catch (NumberFormatException e) {
      return DEFAULT_MAX_FOLDERS;
    }
  }

  /**
   * The shared mailboxes the caller is subscribed to AND currently in -- what the
   * delegated branch of their sync walks.
   * <p>
   * "Currently in" is {@code LAST_ACTIVITY_DATE} within the same activity threshold the
   * mailbox tiers already use, stamped by {@link #touchActivity} when the caller lists
   * one of the mailbox's folders. A delegation nobody opens therefore costs nothing at
   * all -- not a slower tier, nothing -- which is the third of the mitigations that
   * make one mirror per delegate affordable, beside the smaller window and INBOX-only.
   *
   * @param granteeUsername the caller
   * @param activeSince an activity stamp at or after this instant makes a share active
   * @return the active accepted delegations, never null
   */
  public List<EmailDelegation> getActiveDelegations(String granteeUsername, Date activeSince) {
    if (StringUtils.isBlank(granteeUsername) || activeSince == null) {
      return List.of();
    }
    return emailDelegationStorage.getActive(granteeUsername, activeSince);
  }

  /**
   * The folders of one shared mailbox that the caller asked to mirror: opted in and
   * still listed by the server.
   * <p>
   * The delegated INBOX only. Since EXO-90548 the shared mailbox's other folders are
   * discovered and opted in too -- so that opening one refreshes it on the spot -- and
   * they are kept out here, by type: a share the delegate uses costs one folder per
   * period, whatever the owner's mailbox holds (plan S1.7).
   *
   * @param granteeUsername the caller
   * @param delegationId the delegation
   * @return the folders to mirror, never null
   */
  public List<EmailFolder> getSyncableFolders(String granteeUsername, long delegationId) {
    return emailFolderStorage.getDelegatedFolders(granteeUsername, delegationId)
                             .stream()
                             .filter(EmailFolder::isSyncEnabled)
                             .filter(folder -> !folder.isMissing())
                             // The periodic pass keeps to the shared INBOX (plan S1.7): the
                             // owner's other folders are opted in so that opening one
                             // refreshes it, and cost nothing until someone does.
                             .filter(folder -> MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType()))
                             .toList();
  }

  /**
   * Records that the caller is looking at the shared mailbox a folder key belongs to.
   * <p>
   * A no-op, without a query, for a key that is not a delegated folder's -- which is
   * every key of the caller's own mailbox, so the listing path may call this
   * unconditionally. Failure-isolated for the reason the mailbox's own stamp is: a
   * listing must never fail because a stamp did, and a lost stamp costs one sync
   * period of a shared mailbox, not the mail.
   *
   * @param granteeUsername the caller
   * @param folderKey the {@code EMAIL_BOX.FOLDER} discriminator being listed
   */
  public void touchActivity(String granteeUsername, String folderKey) {
    try {
      EmailDelegation delegation = delegationOf(granteeUsername, folderKey);
      if (delegation == null) {
        return;
      }
      Date now = new Date();
      emailDelegationStorage.touchActivity(granteeUsername,
                                           delegation.getId(),
                                           now,
                                           EmailConnectorUtils.getSyncActivityThrottleBefore(now));
    } catch (RuntimeException e) {
      LOG.debug("Could not stamp the activity of user {} on folder {}; the share stands on its previous stamp",
                granteeUsername,
                folderKey,
                e);
    }
  }

  /**
   * The delegation a folder key belongs to, or null when the key names a folder of the
   * caller's own mailbox.
   * <p>
   * Both lookups are scoped to the caller: the folder row by {@code (id, userId)}, the
   * delegation by {@code (id, granteeId)}. A key naming somebody else's folder answers
   * null and is then treated as an own-mailbox key by every caller -- which is safe,
   * because the row it would act on does not exist for this user either. A folder of the
   * caller's registered under a share that no longer resolves for them is refused
   * instead: it is not an own folder, and a null would make it one for every guard.
   *
   * @param username the caller
   * @param folderKey the {@code EMAIL_BOX.FOLDER} discriminator
   * @return the delegation, or null for an own folder
   * @throws DelegationRevokedException when the folder's share no longer resolves for
   *           the caller
   */
  public EmailDelegation delegationOf(String username, String folderKey) {
    if (StringUtils.isBlank(username) || !MailFolder.isCustom(folderKey)) {
      return null;
    }
    EmailFolder folder;
    try {
      folder = emailFolderStorage.getFolder(username, MailFolder.customId(folderKey));
    } catch (IllegalArgumentException malformed) {
      return null;
    }
    if (folder == null || folder.getDelegationId() == null) {
      return null;
    }
    EmailDelegation delegation = emailDelegationStorage.getAsGrantee(username, folder.getDelegationId());
    if (delegation == null) {
      // A folder registered under a share that no longer resolves is not the caller's
      // own folder, which a null here would make it for every guard: refused as a share
      // that is gone, until the folder row goes with it.
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    return delegation;
  }

  /**
   * The rights the server last told us the caller holds on a folder of a shared
   * mailbox, or null when the key is one of their own folders.
   *
   * @param username the caller
   * @param folderKey the {@code EMAIL_BOX.FOLDER} discriminator
   * @return the rights, or null for an own folder
   */
  public MailboxRights rightsOn(String username, String folderKey) {
    EmailFolder folder = delegatedFolderOf(username, folderKey);
    EmailDelegation delegation = folder == null ? null : emailDelegationStorage.getAsGrantee(username, folder.getDelegationId());
    if (folder != null && delegation == null) {
      // A shared folder whose share no longer resolves (see delegationOf): refused as a
      // share that is gone, never read as one of the caller's own folders.
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    return delegation == null ? null : folderRights(folder, delegation);
  }

  /**
   * The key of a shared mailbox's folder of one role -- where a delete, an archive or a
   * "mark as spam" in that mailbox files (EXO-90548): the same share's folder, never one
   * of the caller's own. Missing folders do not count.
   *
   * @param username the delegate
   * @param delegationId the share
   * @param role the role
   * @return the {@code CUSTOM:<id>} key, or null when the share has no such folder
   */
  public String roleFolderKey(String username, long delegationId, FolderRole role) {
    return emailFolderStorage.getDelegatedFolders(username, delegationId)
                             .stream()
                             .filter(folder -> MailFolderView.TYPE_DELEGATED.equals(folder.getType()))
                             .filter(folder -> !folder.isMissing())
                             .filter(folder -> folder.getRole() == role)
                             .map(EmailFolder::getKey)
                             .findFirst()
                             .orElse(null);
  }

  /**
   * Where a mail the delegate sends from a shared mailbox is filed for its owner
   * (EXO-90551): that share's Sent folder, when the delegate may insert into it. The
   * share is resolved with the caller as grantee, so a share of somebody else -- or an
   * unknown id -- is "no such delegation", and one no longer accepted is a revocation:
   * a client-supplied id never selects another user's folder.
   *
   * @param granteeUsername the sender, who must be the share's grantee
   * @param delegationId the share the mail is sent from
   * @return the owner's Sent folder key, or null when the share has no Sent the sender
   *         may file into (no Sent shared, no i there)
   * @throws ObjectNotFoundException when no such share belongs to the sender
   * @throws DelegationRevokedException when the share is no longer accepted
   */
  public String ownerSentFolderKey(String granteeUsername, long delegationId) throws ObjectNotFoundException {
    EmailDelegation delegation = asGrantee(granteeUsername, delegationId);
    if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    String key = roleFolderKey(granteeUsername, delegationId, FolderRole.SENT);
    if (key == null) {
      return null;
    }
    try {
      checkRight(granteeUsername, key, MailboxRights.INSERT);
      return key;
    } catch (MailboxRightMissingException e) {
      return null;
    }
  }

  /**
   * The share a draft is being written in, as the draft's first save records it
   * (EXO-90595): one of the writer's own received shares, whatever its status. Resolved
   * with the caller as grantee, as {@link #ownerSentFolderKey} resolves it, so a
   * client-supplied id never names another user's mailbox: somebody else's share and an
   * unknown id are both "no such delegation". Its status is not checked here: a share
   * that ended while the words were being typed still owns the draft, which keeps them,
   * and every send of it checks the share again and refuses.
   *
   * @param granteeUsername the writer, who must be the share's grantee
   * @param delegationId the share the client names
   * @return the share
   * @throws ObjectNotFoundException when no such share belongs to the writer
   */
  public EmailDelegation requireOwnShare(String granteeUsername, long delegationId) throws ObjectNotFoundException {
    return asGrantee(granteeUsername, delegationId);
  }

  /**
   * The name a mail of the delegate's goes out under, in the owner's name (EXO-90583):
   * the one guard every send in another's name passes, called before anything is built
   * or sent. On an IMAP server it is the only one -- a submission server checks the
   * envelope, and an on-behalf mail's envelope is the delegate's own (EXO-90586) -- so
   * the owner's address and name come from the share's row, never from the request: the
   * caller says which of their shares and which shape, nothing else.
   * <p>
   * Checked in this order, so each refusal names its real cause: the share is the
   * caller's (else "no such delegation") and accepted (else revoked); the owner's consent
   * covers the shape ({@link SendMode#AS} covers on behalf too -- the more transparent
   * shape is always available -- on behalf covers only itself); the administrator has not
   * switched the feature off, and declares the shape for the connector; and the owner's
   * mail server has not refused that shape (or a narrower one) since she last gave her
   * consent -- a refusal as her leaves on her behalf usable (EXO-90626). The
   * last three are the terms of {@link SendMode#usable}, which the delegate's picker is
   * drawn from, so the picker and this guard cannot disagree.
   *
   * @param granteeUsername the sender, who must be the share's grantee
   * @param delegationId the share
   * @param requested the shape asked for, {@link SendMode#ON_BEHALF} or {@link SendMode#AS}
   * @return the identity to build the mail with
   * @throws ObjectNotFoundException when no such share belongs to the sender
   * @throws DelegationRevokedException when the share is no longer accepted
   * @throws SendModeMissingException when the owner's consent does not cover the shape
   * @throws SendModeUnavailableException {@code emailConnector.sendMode.invalid} for no
   *           shape, {@code .disabled}, {@code .unsupported} or {@code .refusedByServer}
   */
  public SendIdentity checkSendMode(String granteeUsername, long delegationId, SendMode requested) throws ObjectNotFoundException,
                                                                                                  SendModeMissingException {
    if (requested == null || requested == SendMode.NONE) {
      throw new SendModeUnavailableException(SEND_MODE_INVALID_MESSAGE);
    }
    EmailDelegation delegation = asGrantee(granteeUsername, delegationId);
    if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    if (!delegation.allowsSend(requested)) {
      throw new SendModeMissingException(requested);
    }
    if (!SendMode.isEnabled()) {
      throw new SendModeUnavailableException(SEND_MODE_DISABLED_MESSAGE);
    }
    if (!SendMode.declaredFor(delegation.getConnectorId()).contains(requested)) {
      throw new SendModeUnavailableException(SEND_MODE_UNSUPPORTED_MESSAGE);
    }
    if (SendMode.refusedByServer(requested, delegation.getSendRefusedDate(), delegation.getSendRefusedMode())) {
      throw new SendModeUnavailableException(SendModeUnavailableException.REFUSED_BY_SERVER);
    }
    String ownerName = ownerFullName(delegation);
    return new SendIdentity(requested,
                            delegationId,
                            delegation.getOwnerMailbox(),
                            // The name falls back on the address when the profile has none:
                            // a display name that repeats the address says nothing more.
                            StringUtils.equalsIgnoreCase(ownerName, delegation.getOwnerMailbox()) ? null : ownerName,
                            delegation.getSendModeDate());
  }

  /**
   * Records that the owner's mail server refused a mail the delegate sent in her name
   * (EXO-90583), on the consent it was sent under and in the shape it was sent in
   * (EXO-90626): the owner's sharing screen and the delegate's band then say so, and that
   * shape -- both, when it was on her behalf -- is no longer offered until the owner sets
   * it again, which clears the refusal. Written alone, by the grantee, and only while the
   * row still carries that very consent: an owner who withdrew or set it again meanwhile
   * is not overridden. The server's own text is never kept.
   *
   * @param granteeUsername the sender
   * @param identity what the mail was sent under
   * @return true when the refusal was recorded
   */
  public boolean markSendRefused(String granteeUsername, SendIdentity identity) {
    boolean marked = emailDelegationStorage.markSendRefused(granteeUsername,
                                                            identity.delegationId(),
                                                            identity.consentDate(),
                                                            identity.mode());
    LOG.warn("The mail server refused a mail sent in another's name: actor={} mode={} ownerMailbox={} recorded={}",
             granteeUsername,
             identity.mode(),
             identity.ownerMailbox(),
             marked);
    return marked;
  }

  /**
   * The mailbox a draft or a scheduled mail of the writer's was written in, as the
   * "Scheduled" view names it (EXO-90595): its owner, and whether it is still shared
   * with the writer. Only among the writer's own received shares, whatever their
   * status -- an ended share is named, so the view can say why the mail cannot go.
   *
   * @param granteeUsername the writer
   * @param delegationId the share the draft records
   * @return the mailbox, or null when no such share belongs to the writer
   */
  public DraftMailbox draftMailbox(String granteeUsername, long delegationId) {
    EmailDelegation delegation = emailDelegationStorage.getAsGrantee(granteeUsername, delegationId);
    if (delegation == null) {
      return null;
    }
    return new DraftMailbox(delegationId,
                            ownerFullName(delegation),
                            delegation.getOwnerMailbox(),
                            delegation.getStatus() == DelegationStatus.ACCEPTED);
  }

  /**
   * The mailboxes a page of the writer's drafts or scheduled mails were written in
   * (EXO-90595), each share looked up once however many of the page's mails it holds.
   * A share that does not resolve -- not the writer's, or unreadable -- reads as not
   * shared, never as the writer's own mailbox: that is the answer that stops a send.
   * Never fails the page.
   *
   * @param granteeUsername the writer
   * @param delegationIds the shares the page's drafts record; nulls are skipped
   * @return the mailbox of each share, by id
   */
  public Map<Long, DraftMailbox> draftMailboxes(String granteeUsername, Collection<Long> delegationIds) {
    Map<Long, DraftMailbox> mailboxes = new HashMap<>();
    if (delegationIds == null) {
      return mailboxes;
    }
    for (Long delegationId : delegationIds) {
      if (delegationId == null || mailboxes.containsKey(delegationId)) {
        continue;
      }
      DraftMailbox mailbox;
      try {
        mailbox = draftMailbox(granteeUsername, delegationId);
      } catch (RuntimeException e) {
        LOG.debug("The mailbox of a draft of user {} could not be named", granteeUsername, e);
        mailbox = null;
      }
      mailboxes.put(delegationId, mailbox != null ? mailbox : new DraftMailbox(delegationId, null, null, false));
    }
    return mailboxes;
  }

  /**
   * A mailbox shared with the caller, named the way a person or an agent names it
   * (EXO-90555): by its address, or by its owner's eXo username, ignoring case. The ONE
   * place an agent's {@code mailbox} argument is resolved, and it resolves among
   * {@link #getSharedMailboxes} alone -- the caller's own received shares, ACCEPTED,
   * with a registered INBOX -- so a pending, declined, revoked or gone share, somebody
   * else's share, a share without a mirror and a name that matches nothing all get the
   * same answer: not found. Nothing distinguishes "not yours" from "does not exist".
   * <p>
   * A blank name resolves to nothing either: "the user's own mailbox" is the caller's
   * decision to make by not naming one, never this method's fallback. And nothing
   * resolves while the caller's own mail access is switched off
   * ({@link #getUsableSharedMailboxes}).
   *
   * @param granteeUsername the caller
   * @param mailbox the owner's mailbox address or eXo username
   * @return the shared mailbox, never null
   * @throws ObjectNotFoundException when no accepted share of the caller's has that name
   */
  public SharedMailboxEntry getSharedMailbox(String granteeUsername, String mailbox) throws ObjectNotFoundException {
    String wanted = StringUtils.trimToNull(mailbox);
    if (wanted == null) {
      throw new ObjectNotFoundException(SHARED_MAILBOX_NOT_FOUND_MESSAGE);
    }
    return getUsableSharedMailboxes(granteeUsername).stream()
                                              .filter(entry -> wanted.equalsIgnoreCase(entry.ownerMailbox())
                                                  || wanted.equalsIgnoreCase(entry.ownerId()))
                                              .findFirst()
                                              .orElseThrow(() -> new ObjectNotFoundException(SHARED_MAILBOX_NOT_FOUND_MESSAGE));
  }

  /**
   * The shared mailboxes an agent may work in (EXO-90555): {@link #getSharedMailboxes},
   * while the caller may use mail at all -- the email feature on, their connector active
   * and theirs ({@code UserEmailSettingService.canConnect}, the switch every one of the
   * caller's own mailbox reads is behind) -- and none otherwise. A shared mailbox is
   * reached through the caller's own session, so it is switched off with it.
   *
   * @param granteeUsername the caller
   * @return the entries, empty when the caller's mail access is switched off
   */
  public List<SharedMailboxEntry> getUsableSharedMailboxes(String granteeUsername) {
    UserEmailSetting setting = StringUtils.isBlank(granteeUsername) ? null : userEmailSettingService.getUserEmailSetting(granteeUsername);
    if (setting == null || StringUtils.isBlank(setting.getEmailConnectorId())
        || !userEmailSettingService.canConnect(Long.parseLong(setting.getEmailConnectorId()), granteeUsername)) {
      return List.of();
    }
    return getSharedMailboxes(granteeUsername);
  }

  /**
   * The key of a shared mailbox's folder of one kind, when that folder is in the
   * caller's mirror (EXO-90555): registered for that share (by DELEGATION_ID), still
   * listed by the server, readable with the caller's letters on it, opted in, and synced
   * at least once. The periodic pass mirrors the shared INBOX only; the owner's other
   * folders are mirrored once somebody opens them, so a folder can be shared and still
   * hold nothing yet -- which is "not available", never "no mail".
   *
   * @param granteeUsername the caller
   * @param share the shared mailbox, as {@link #getSharedMailbox} resolved it
   * @param folder {@code INBOX} (or blank), {@code SENT} or {@code ARCHIVE}
   * @return the {@code CUSTOM:<id>} key, or null when that folder is not in the mirror
   * @throws IllegalArgumentException {@code emailConnector.folder.notBrowsable} for any
   *           other folder
   */
  public String getMirroredFolderKey(String granteeUsername, SharedMailboxEntry share, String folder) {
    boolean inbox = StringUtils.isBlank(folder) || MailFolder.INBOX.equals(folder);
    if (!inbox && !MailFolder.SENT.equals(folder) && !MailFolder.ARCHIVE.equals(folder)) {
      throw new IllegalArgumentException("emailConnector.folder.notBrowsable");
    }
    return mirroredFolderKey(emailFolderStorage.getDelegatedFolders(granteeUsername, share.delegationId()),
                             share,
                             inbox ? MailFolder.INBOX : folder);
  }

  /**
   * Which of a shared mailbox's INBOX, SENT and ARCHIVE are in the caller's mirror
   * (EXO-90555), by the rule of {@link #getMirroredFolderKey}, from one read of the
   * share's folders.
   *
   * @param granteeUsername the caller
   * @param share the shared mailbox, as {@link #getSharedMailbox} resolved it
   * @return the available folders among INBOX, SENT and ARCHIVE, in that order
   */
  public List<String> getMirroredFolders(String granteeUsername, SharedMailboxEntry share) {
    List<EmailFolder> folders = emailFolderStorage.getDelegatedFolders(granteeUsername, share.delegationId());
    return Stream.of(MailFolder.INBOX, MailFolder.SENT, MailFolder.ARCHIVE)
                 .filter(folder -> mirroredFolderKey(folders, share, folder) != null)
                 .toList();
  }

  /**
   * The rule of {@link #getMirroredFolderKey}, over a share's registered folders: the
   * folder of that kind still listed, opted in, synced at least once, and readable with
   * the caller's letters on it.
   *
   * @param folders the share's registered folders
   * @param share the shared mailbox
   * @param folder INBOX, SENT or ARCHIVE
   * @return the key, or null
   */
  private static String mirroredFolderKey(List<EmailFolder> folders, SharedMailboxEntry share, String folder) {
    boolean inbox = MailFolder.INBOX.equals(folder);
    FolderRole role = MailFolder.SENT.equals(folder) ? FolderRole.SENT : FolderRole.ARCHIVE;
    return folders.stream()
                  .filter(candidate -> inbox ? MailFolderView.TYPE_DELEGATED_INBOX.equals(candidate.getType())
                                             : MailFolderView.TYPE_DELEGATED.equals(candidate.getType())
                                                 && candidate.getRole() == role)
                  .filter(candidate -> !candidate.isMissing())
                  .filter(EmailFolder::isSyncEnabled)
                  .filter(candidate -> candidate.getLastSyncDate() != null)
                  .filter(candidate -> folderRights(candidate, share.rights()).canRead())
                  .map(EmailFolder::getKey)
                  .findFirst()
                  .orElse(null);
  }


  /**
   * Whether an administrator left the owner's Sent copy on (EXO-90551). A setting that
   * cannot be read answers no rather than failing the switcher: the switcher then
   * promises no copy, which is the safe side of the promise.
   *
   * @return true when the copy is switched on
   */
  private boolean isSentCopyEnabled() {
    try {
      return emailConnectorService.isSharedMailboxSentCopyEnabled();
    } catch (RuntimeException e) {
      LOG.debug("Could not read whether the owner's Sent copy is switched on; the switcher promises none", e);
      return false;
    }
  }

  /**
   * Whether a mail sent from this share is filed in its owner's Sent (EXO-90551), for the
   * switcher entry, from the rows the list already holds: the answer
   * {@link #ownerSentFolderKey} gives for an accepted share -- the share's Sent, still
   * listed, and the delegate's letters on it holding i -- without reading the share and
   * its folders again per entry. Both read the letters through {@link #folderRights}, so
   * the promise and the send agree.
   *
   * @param folders the share's registered folders
   * @param delegation the accepted share
   * @return true when the copy will be filed
   */
  private static boolean sentCopyOf(List<EmailFolder> folders, EmailDelegation delegation) {
    return folders.stream()
                  .filter(folder -> MailFolderView.TYPE_DELEGATED.equals(folder.getType()))
                  .filter(folder -> !folder.isMissing())
                  .filter(folder -> folder.getRole() == FolderRole.SENT)
                  .findFirst()
                  .map(folder -> folderRights(folder, delegation).has(MailboxRights.INSERT))
                  .orElse(false);
  }

  /**
   * The role a folder key has in the owner's mailbox, when it is a folder of a shared
   * mailbox of the caller's.
   *
   * @param username the caller
   * @param folderKey the key
   * @return the role, null for the shared INBOX, a folder without role, or an own folder
   */
  public FolderRole roleOf(String username, String folderKey) {
    EmailFolder folder = delegatedFolderOf(username, folderKey);
    return folder == null ? null : folder.getRole();
  }

  /**
   * Re-reads the caller's letters on one folder of a shared mailbox, on the caller's own
   * store -- after a write the server acknowledged but did not do (Dovecot answers an
   * expunge it refused with a tagged OK, EXO-90548), so the next attempt is refused by
   * eXo with the right reason and the chrome stops offering it. The shared INBOX goes
   * through {@link #refreshGranteeRights}. Best-effort: a failure leaves the letters as
   * they were.
   *
   * @param username the delegate
   * @param folderKey the folder's key
   * @param store the delegate's connected store, borrowed
   */
  public void refreshFolderRights(String username, String folderKey, Store store) {
    EmailFolder folder = delegatedFolderOf(username, folderKey);
    EmailDelegation delegation = folder == null ? null : emailDelegationStorage.getAsGrantee(username, folder.getDelegationId());
    if (folder != null && delegation == null) {
      // A shared folder whose share no longer resolves (see delegationOf): refused as a
      // share that is gone, never read as one of the caller's own folders.
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    if (delegation == null || delegation.getStatus() != DelegationStatus.ACCEPTED) {
      return;
    }
    if (MailFolderView.TYPE_DELEGATED_INBOX.equals(folder.getType())) {
      refreshGranteeRights(username, delegation, store);
      return;
    }
    EmailConnector connector = emailConnectorService.getEmailConnector(delegation.getConnectorId());
    if (connector == null) {
      return;
    }
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    MailboxAclSession session = new MailboxAclSession(connector, username, delegation.getGranteeMailbox(), () -> store, null);
    try {
      MailboxRights rights = rightsOf(engine, session, folder.getRemoteName());
      emailFolderStorage.updateDelegatedRights(username, folder.getId(), delegation.getId(), folder.getRole(), rights.letters(), new Date());
    } catch (MailboxAclException e) {
      LOG.debug("The rights of {} on folder {} could not be re-read ({})", username, folderKey, e.getCode());
    }
  }

  /**
   * The registered folder a key names, when it is a folder of a shared mailbox of the
   * caller's; null for an own folder, an unknown key or a malformed one.
   *
   * @param username the caller
   * @param folderKey the {@code EMAIL_BOX.FOLDER} discriminator
   * @return the delegated folder, or null
   */
  private EmailFolder delegatedFolderOf(String username, String folderKey) {
    if (StringUtils.isBlank(username) || !MailFolder.isCustom(folderKey)) {
      return null;
    }
    EmailFolder folder;
    try {
      folder = emailFolderStorage.getFolder(username, MailFolder.customId(folderKey));
    } catch (IllegalArgumentException malformed) {
      return null;
    }
    return folder == null || folder.getDelegationId() == null ? null : folder;
  }

  /**
   * <b>The guard.</b> Refuses an operation on a folder of a shared mailbox when the
   * right it needs is not among the letters the server grants the caller there -- on
   * that folder since EXO-90548, whose letters may differ from the INBOX's.
   * <p>
   * Three things about it are deliberate.
   * <ul>
   * <li><b>An own folder passes untouched.</b> The check is "is this key delegated, and
   * if so may I", never "is this key mine" -- so it can be put in front of every write
   * path without changing what any of them do for the mailbox the user owns.</li>
   * <li><b>A share that is no longer accepted is a {@link DelegationRevokedException},
   * not a refusal.</b> The two mean different things to the interface: the first says
   * "this mailbox is gone, leave it", the second says "you may not do THAT here".</li>
   * <li><b>It is not the enforcement.</b> The server enforces the ACL and would refuse
   * the same operation itself; this turns its {@code NO} -- which arrives as a
   * protocol exception whose text may name internal paths and users -- into a message
   * code, and stops eXo optimistically writing a local change the server was never
   * going to keep.</li>
   * </ul>
   *
   * @param username the caller
   * @param folderKey the {@code EMAIL_BOX.FOLDER} discriminator acted on
   * @param right the RFC 4314 letter the operation needs
   * @throws MailboxRightMissingException when the folder is delegated and the letter is
   *           not held
   * @throws DelegationRevokedException when the share is no longer accepted
   */
  public void checkRight(String username, String folderKey, char right) throws MailboxRightMissingException {
    EmailFolder folder = delegatedFolderOf(username, folderKey);
    EmailDelegation delegation = folder == null ? null : emailDelegationStorage.getAsGrantee(username, folder.getDelegationId());
    if (folder != null && delegation == null) {
      // A shared folder whose share no longer resolves (see delegationOf): refused as a
      // share that is gone, never read as one of the caller's own folders.
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    if (delegation == null) {
      return;
    }
    if (delegation.getStatus() != DelegationStatus.ACCEPTED) {
      throw new DelegationRevokedException(DelegationRevokedException.REVOKED);
    }
    // THAT folder's letters (EXO-90548): an Editor holds e on INBOX and not on Trash.
    MailboxRights rights = folderRights(folder, delegation);
    if (!rights.has(right)) {
      LOG.debug("User {} was refused right '{}' on delegated folder {} of mailbox {} (rights {})",
                username,
                right,
                folderKey,
                delegation.getOwnerMailbox(),
                rights.letters());
      throw new MailboxRightMissingException(right);
    }
  }

  /**
   * Refuses an operation that only makes sense on a folder of the caller's OWN mailbox,
   * addressed by its registry id: creating, renaming or deleting a folder belongs to
   * whoever owns the mailbox, and a delegate is never offered it.
   * <p>
   * Why by id rather than by letter. Rename and delete of a mailbox are RFC 4314's
   * {@code x}, which eXo never grants and never will from its own presets, so the
   * letter check would be a refusal in every case that can arise -- but it would ALSO
   * admit the case where a server-made share happens to carry {@code x}, and let a
   * delegate rename or destroy a folder of somebody else's mailbox from a screen that
   * only ever meant to manage their own. The folder-settings screen does not list
   * delegated folders at all; this is what makes the REST endpoints behind it agree.
   *
   * @param username the caller
   * @param folderId the registry id
   * @throws MailboxRightMissingException always, when the folder is a delegated one
   */
  public void checkOwnFolder(String username, long folderId) throws MailboxRightMissingException {
    EmailFolder folder = emailFolderStorage.getFolder(username, folderId);
    if (folder != null && folder.getDelegationId() != null) {
      throw new MailboxRightMissingException(MailboxRights.DELETE_MAILBOX);
    }
  }

  // ---------------------------------------------------------------------------------
  // Resolution
  // ---------------------------------------------------------------------------------

  /**
   * The IMAP identifier of a grantee, from THEIR OWN connected setting on the given
   * preset -- the one way eXo knows an identifier without trusting typed input. The
   * user must exist and be enabled, and must be connected on the same preset as the
   * owner; otherwise the grant is refused with the code that tells the owner what to do.
   * <p>
   * TODO (phase 0): the identifier is the login the grantee connects with
   * ({@code UserEmailSetting.emailAddress}). Whether a server's ACL names the user by
   * that login, by its local part, or by a directory id is a live check per server; a
   * connector whose credentials provider derives the login (the sudo providers) is a
   * second question.
   *
   * @param granteeUsername the eXo username
   * @param connectorId the owner's connector preset
   * @return the identifier
   * @throws IllegalArgumentException with a message code when the user is unknown or
   *           not connected on that preset
   */
  String resolveGranteeIdentifier(String granteeUsername, long connectorId) {
    if (identityManager != null) {
      Identity identity = identityManager.getOrCreateUserIdentity(granteeUsername);
      if (identity == null || !identity.isEnable() || identity.isDeleted()) {
        throw new IllegalArgumentException(GRANTEE_UNKNOWN_MESSAGE);
      }
    }
    String identifier = resolveGranteeIdentifierOrNull(granteeUsername, connectorId);
    if (identifier == null) {
      throw new IllegalArgumentException(GRANTEE_NOT_CONNECTED_MESSAGE);
    }
    return identifier;
  }

  /**
   * The identifier of a user connected on a preset, or null when they are not.
   *
   * @param username the eXo username
   * @param connectorId the connector preset
   * @return the identifier, or null
   */
  private String resolveGranteeIdentifierOrNull(String username, long connectorId) {
    UserEmailSetting setting = userEmailSettingService.getUserEmailSetting(username);
    if (setting == null || StringUtils.isBlank(setting.getEmailConnectorId())
        || !EmailConnectorUtils.sameConnector(setting.getEmailConnectorId(), connectorId)) {
      return null;
    }
    return mailboxIdentifier(setting);
  }

  /**
   * The eXo users connected on a preset whom the server named, by the identifier they
   * connect with, for mapping the server's identifiers back to people. Reads the stored
   * address of each connected user of the preset, nothing else of their setting.
   *
   * @param connectorId the connector preset
   * @return identifier (lower-case) to username
   */
  private Map<String, String> connectedUsersByIdentifier(long connectorId, Collection<String> identifiers) {
    Set<String> wanted = new HashSet<>();
    for (String identifier : identifiers) {
      if (StringUtils.isNotBlank(identifier)) {
        wanted.add(identifier.trim().toLowerCase(Locale.ROOT));
      }
    }
    Map<String, String> users = new HashMap<>();
    for (String username : userEmailSettingService.getUserEmailSettingsByEmailConnectorId(connectorId)) {
      // The stored address alone: no connector read, no credential decoded, for a map
      // that only names people.
      String address = userEmailSettingService.getStoredEmailAddress(username);
      if (address == null) {
        continue;
      }
      String key = address.toLowerCase(Locale.ROOT);
      String localPart = key.contains("@") ? key.substring(0, key.indexOf('@')) : key;
      // Only the identifiers the server named, by the address or by its local part (see
      // ownerFor): the rest of the preset's users are nobody's business here.
      if (wanted.contains(key) || wanted.contains(localPart)) {
        users.putIfAbsent(key, username);
      }
    }
    return users;
  }

  /**
   * The identifier of a mailbox as its ACL and namespace name it, from its owner's
   * setting.
   *
   * @param setting the connected setting
   * @return the identifier
   */
  private String mailboxIdentifier(UserEmailSetting setting) {
    return StringUtils.trimToNull(setting.getEmailAddress());
  }

  /**
   * The owner's ACL merged with eXo's rows. Every ACL entry but the owner's own and
   * {@code anyone} is an entry of the list; rows the ACL no longer carries are revoked;
   * connected users the ACL carries without a row get an available one.
   *
   * @param ownerUsername the owner
   * @param ownerMailbox the owner's identifier
   * @param connector the preset
   * @param acl the server's entries
   * @param rows eXo's rows for this owner
   * @return the entries, server order
   */
  private List<DelegationGrantee> merge(String ownerUsername,
                                        String ownerMailbox,
                                        EmailConnector connector,
                                        List<MailboxAce> acl,
                                        List<EmailDelegation> rows) {
    Map<String, String> connected = connectedUsersByIdentifier(connector.getId(), acl.stream().map(MailboxAce::identifier).toList());
    Map<String, EmailDelegation> rowsByGrantee = new HashMap<>();
    for (EmailDelegation row : rows) {
      if (connector.getId().equals(row.getConnectorId()) && ownerMailbox.equalsIgnoreCase(row.getOwnerMailbox())) {
        rowsByGrantee.put(row.getGranteeId(), row);
      }
    }
    List<DelegationGrantee> grantees = new ArrayList<>();
    Set<String> seenGrantees = new HashSet<>();
    for (MailboxAce ace : acl) {
      String identifier = StringUtils.trimToEmpty(ace.identifier());
      if (identifier.isEmpty() || identifier.equalsIgnoreCase(ownerMailbox) || ANYONE.equalsIgnoreCase(identifier)) {
        continue;
      }
      String granteeId = connected.get(identifier.toLowerCase(Locale.ROOT));
      EmailDelegation row = granteeId == null ? rowByIdentifier(rows, identifier) : rowsByGrantee.get(granteeId);
      if (row != null && StringUtils.isBlank(row.getGranteeMailbox())) {
        // A row discovery created before it recorded the grantee's identifier: the ACL
        // names it, so it is written now, alone, and a later revoke has its entry.
        EmailDelegation named = emailDelegationStorage.updateGranteeMailbox(ownerUsername, row.getId(), identifier);
        row = named == null ? row : named;
      }
      if (row == null && granteeId != null) {
        row = new EmailDelegation();
        row.setGranteeId(granteeId);
        row.setOwnerId(ownerUsername);
        row.setOwnerMailbox(ownerMailbox);
        row.setGranteeMailbox(identifier);
        row.setConnectorId(connector.getId());
        row.setPreset(ace.preset() == null ? DelegationPreset.CUSTOM : ace.preset());
        row.setRights(ace.rights().letters());
        row.setNativeRights(ace.nativeRights());
        row.setStatus(DelegationStatus.AVAILABLE);
        row.setOrigin(DelegationOrigin.SERVER);
        row.setLastRightsCheckDate(new Date());
        if (ace.scope() == AclScope.MAILBOX) {
          // Made on the server for the whole mailbox (EXO-90816): no folder is chosen
          // one by one in it.
          row.setGrantedRoles(EmailDelegation.GRANTED_WHOLE_MAILBOX);
        }
        row = createOrReread(row);
      } else if (row != null && (row.getStatus() == DelegationStatus.REVOKED || row.getStatus() == DelegationStatus.GONE)) {
        // The owner's own ACL names the grantee again: the share stands on the
        // server, so the row is not left dead in eXo -- offered to the grantee again,
        // with the letters the ACL holds.
        row.setRights(ace.rights().letters());
        row.setNativeRights(ace.nativeRights());
        row = reopen(row);
      } else if (row != null && row.getStatus() != DelegationStatus.ACCEPTED
                 && (!ace.rights().letters().equals(row.getRights())
                     || !StringUtils.equals(ace.nativeRights(), row.getNativeRights()))) {
        // Not on a share in use (EXO-90557): its stored rights are what the grantee's own
        // MYRIGHTS answered at their last sync (refreshGranteeRights) -- what their
        // mailbox's controls and guards read -- and the owner's ACE, which a server may
        // spell differently, is shown to the owner from the ACL itself, not from the row.
        // Targeted (EXO-90548): an Extend of a pending share may have
        // written its folder roles since these rows were read.
        EmailDelegation refreshed = emailDelegationStorage.updateOfferedRights(ownerUsername,
                                                                              row.getId(),
                                                                              ace.rights().letters(),
                                                                              ace.nativeRights());
        row = refreshed == null ? row : refreshed;
      }
      if (row != null) {
        seenGrantees.add(row.getGranteeId());
      }
      grantees.add(DelegationGrantee.of(ace, row == null ? granteeId : row.getGranteeId(), row));
    }
    for (EmailDelegation row : rowsByGrantee.values()) {
      if (seenGrantees.contains(row.getGranteeId())) {
        continue;
      }
      if (row.getStatus() == DelegationStatus.PENDING || row.getStatus() == DelegationStatus.ACCEPTED
          || row.getStatus() == DelegationStatus.DECLINED || row.getStatus() == DelegationStatus.AVAILABLE) {
        // The server no longer carries the entry: an administrator, the server's own
        // interface, or the revoke the owner just asked for removed it. The server is
        // the truth.
        markRevoked(row, DelegationStatus.REVOKED);
      }
      // And it is NOT a grantee any more, so it does not belong in a list of who holds
      // access. Adding it here made a successful revoke look like a failed one: the row
      // went REVOKED on the server and in the database, and came straight back to the
      // screen the owner had just removed it from, with no way to remove it again.
    }
    return grantees;
  }

  /**
   * eXo's rows as entries, for a server on which the ACL cannot be read.
   *
   * @param rows the owner's rows
   * @return the entries
   */
  private List<DelegationGrantee> rowsOnly(List<EmailDelegation> rows) {
    List<DelegationGrantee> grantees = new ArrayList<>();
    for (EmailDelegation row : rows) {
      grantees.add(new DelegationGrantee(row.getGranteeMailbox(),
                                         row.getGranteeId(),
                                         row,
                                         row.getPreset(),
                                         row.getRights(),
                                         row.getNativeRights(),
                                         row.getMailboxRights().affordances(),
                                         List.of(),
                                         null,
                                         false,
                                         row.grantsWholeMailbox() ? AclScope.MAILBOX : AclScope.FOLDER));
    }
    return grantees;
  }

  /**
   * The row whose grant was written for an identifier, for a grantee who has since
   * disconnected (no longer mapped through their setting).
   *
   * @param rows the owner's rows
   * @param identifier the ACL identifier
   * @return the row, or null
   */
  private EmailDelegation rowByIdentifier(List<EmailDelegation> rows, String identifier) {
    for (EmailDelegation row : rows) {
      if (identifier.equalsIgnoreCase(row.getGranteeMailbox())) {
        return row;
      }
    }
    return null;
  }

  /**
   * Walks the caller's Other Users namespace and reconciles it with their rows. Not
   * gated on NAMESPACE being advertised: the engine finds the prefix from the
   * session's own LIST when it is not (Stalwart served {@code Shared Folders/} without
   * advertising it -- plan, section 13.C); only an unsupported server skips the walk.
   *
   * @param granteeUsername the caller
   * @throws IllegalAccessException when the caller has no connected mailbox
   * @throws MailboxAclException when the server cannot be asked
   */
  private void discoverShares(String granteeUsername) throws IllegalAccessException {
    UserEmailSetting granteeSetting = connectedSetting(granteeUsername);
    EmailConnector connector = connectorOf(granteeSetting);
    MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
    List<EmailDelegation> rows = emailDelegationStorage.getReceived(granteeUsername);
    try (MailboxAclSession session = session(connector, granteeUsername, mailboxIdentifier(granteeSetting))) {
      if (!engine.probe(session).supported()) {
        return;
      }
      List<SharedMailbox> shared = engine.listSharedMailboxes(session);
      Map<String, String> connected = null;
      Set<String> listedRoots = new HashSet<>();
      for (SharedMailbox mailbox : shared) {
        listedRoots.add(mailbox.remoteRoot());
        EmailDelegation known = rowFor(rows, connector.getId(), mailbox);
        if (known != null) {
          if (known.getStatus() == DelegationStatus.REVOKED || known.getStatus() == DelegationStatus.GONE) {
            // The server lists the share again: a transient refusal, the stale
            // rights window, a listing miss -- REVOKED was one negative answer, not the
            // truth. Offered again, never subscribed on the grantee's behalf.
            reopen(known);
          }
          continue;
        }
        if (connected == null) {
          connected = connectedUsersByIdentifier(connector.getId(), shared.stream().map(SharedMailbox::ownerIdentifier).toList());
        }
        MailboxRights rights;
        try {
          rights = engine.myRights(session, mailbox.inboxName());
        } catch (MailboxAclException e) {
          LOG.debug("MYRIGHTS on shared mailbox '{}' refused for {}: {}", mailbox.remoteRoot(), granteeUsername, e.getDetail());
          continue;
        }
        EmailDelegation row = new EmailDelegation();
        row.setGranteeId(granteeUsername);
        // The grantee's own identifier, the entry a revoke removes: recorded now, so the
        // owner can still revoke once this grantee has disconnected from eXo.
        row.setGranteeMailbox(mailboxIdentifier(granteeSetting));
        row.setOwnerId(ownerFor(connected, mailbox.ownerIdentifier()));
        row.setOwnerMailbox(mailbox.ownerIdentifier());
        row.setConnectorId(connector.getId());
        row.setRemoteRoot(mailbox.remoteRoot());
        row.setPreset(engine.presetOf(rights));
        row.setRights(rights.letters());
        row.setNativeRights(rights.letters());
        row.setStatus(DelegationStatus.AVAILABLE);
        row.setOrigin(DelegationOrigin.SERVER);
        row.setLastRightsCheckDate(new Date());
        createOrReread(row);
      }
      for (EmailDelegation row : rows) {
        if (row.getStatus() == DelegationStatus.ACCEPTED && connector.getId().equals(row.getConnectorId())
            && row.getRemoteRoot() != null && !listedRoots.contains(row.getRemoteRoot())) {
          markRevoked(row, DelegationStatus.GONE);
        }
      }
    }
  }

  /**
   * Offers again a share eXo had ended (REVOKED, GONE) that the server lists again
   *: back to AVAILABLE -- proposed to the grantee, never subscribed on their
   * behalf -- with its revoke date cleared and its rights checked now. It comes back
   * with no consent to writing in the owner's name: whatever the ended share carried is
   * never restored (EXO-90582).
   *
   * @param row the ended row
   * @return the row as it now stands
   */
  private EmailDelegation reopen(EmailDelegation row) {
    LOG.info("Mailbox delegation listed again by the server: grantee={} ownerMailbox={}", row.getGranteeId(), row.getOwnerMailbox());
    // Only the reopening's columns, on a row still ended: the listing that found the
    // share again read the row before its server calls.
    EmailDelegation reopened = emailDelegationStorage.reopen(row.getId());
    if (reopened == null) {
      row.setStatus(DelegationStatus.AVAILABLE);
      row.setRevokedDate(null);
      row.setLastRightsCheckDate(new Date());
      return withoutSendMode(row);
    }
    return withoutSendMode(reopened);
  }

  /**
   * Creates a row a listing found, or answers the one a concurrent listing -- another
   * tab, another node -- created first under the same key: the unique key
   * refuses the second insert, and the share is the same share either way.
   *
   * @param row the row to create
   * @return the row as stored, or null when neither could be read
   */
  private EmailDelegation createOrReread(EmailDelegation row) {
    try {
      return emailDelegationStorage.create(row);
    } catch (DataIntegrityViolationException raced) {
      LOG.debug("A concurrent listing created the share of {} on {} first", row.getGranteeId(), row.getOwnerMailbox());
      return emailDelegationStorage.getByKey(row.getGranteeId(), row.getConnectorId(), row.getOwnerMailbox());
    }
  }

  /**
   * The row of a listed shared mailbox among the caller's rows, matched the way
   * {@link MailboxAclEngine#findSharedMailbox} matches: remote root, whole identifier,
   * then local part -- that one only when a single row has it.
   *
   * @param rows the caller's rows
   * @param connectorId the preset
   * @param mailbox the listed mailbox
   * @return the row, or null
   */
  private EmailDelegation rowFor(List<EmailDelegation> rows, long connectorId, SharedMailbox mailbox) {
    String segment = StringUtils.trimToEmpty(mailbox.ownerIdentifier()).toLowerCase(Locale.ROOT);
    EmailDelegation byLocalPart = null;
    boolean ambiguous = false;
    for (EmailDelegation row : rows) {
      if (!Long.valueOf(connectorId).equals(row.getConnectorId())) {
        continue;
      }
      if (mailbox.remoteRoot() != null && mailbox.remoteRoot().equals(row.getRemoteRoot())) {
        return row;
      }
      String owner = StringUtils.trimToEmpty(row.getOwnerMailbox()).toLowerCase(Locale.ROOT);
      if (segment.equals(owner)) {
        return row;
      }
      String localPart = owner.contains("@") ? owner.substring(0, owner.indexOf('@')) : owner;
      if (segment.equals(localPart)) {
        // Only when it is the one row with that local part.
        ambiguous = byLocalPart != null;
        byLocalPart = row;
      }
    }
    return ambiguous ? null : byLocalPart;
  }

  /**
   * The eXo user a namespace segment maps to, whole identifier then local part -- that
   * one only when a single connected user has it.
   *
   * @param connected identifier (lower-case) to username
   * @param ownerIdentifier the segment
   * @return the username, or null
   */
  private String ownerFor(Map<String, String> connected, String ownerIdentifier) {
    String segment = StringUtils.trimToEmpty(ownerIdentifier).toLowerCase(Locale.ROOT);
    String owner = connected.get(segment);
    if (owner != null) {
      return owner;
    }
    // The local part only when exactly one connected user has it: on a preset
    // serving several domains, "anne" is nobody in particular.
    String byLocalPart = null;
    for (Map.Entry<String, String> entry : connected.entrySet()) {
      String key = entry.getKey();
      String localPart = key.contains("@") ? key.substring(0, key.indexOf('@')) : key;
      if (localPart.equals(segment)) {
        if (byLocalPart != null && !byLocalPart.equals(entry.getValue())) {
          return null;
        }
        byLocalPart = entry.getValue();
      }
    }
    return byLocalPart;
  }

  /**
   * Registers the shared INBOX as a folder of the grantee, or adopts the row the
   * grantee's own discovery walk already registered under that remote name.
   *
   * @param granteeUsername the grantee
   * @param delegation the accepted row
   * @param shared the mailbox as the namespace listed it
   */
  private void registerDelegatedInbox(String granteeUsername, EmailDelegation delegation, SharedMailbox shared) {
    Date now = new Date();
    EmailFolder existing = emailFolderStorage.getFolderByRemoteName(granteeUsername, shared.inboxName());
    if (existing != null) {
      if (!delegation.getId().equals(existing.getDelegationId())) {
        emailFolderStorage.adoptAsDelegated(granteeUsername, existing.getId(), delegation.getId(), MailFolderView.TYPE_DELEGATED_INBOX);
      }
      enableDelegatedInboxSync(granteeUsername, existing, now);
      return;
    }
    EmailFolder folder = new EmailFolder();
    folder.setUserId(granteeUsername);
    folder.setRemoteName(shared.inboxName());
    folder.setDisplayName(MailFolder.INBOX);
    folder.setDelimiter(shared.delimiter());
    folder.setType(MailFolderView.TYPE_DELEGATED_INBOX);
    folder.setDelegationId(delegation.getId());
    folder.setDiscoveredDate(now);
    folder.setLastSeenDate(now);
    enableDelegatedInboxSync(granteeUsername, emailFolderStorage.createFolder(folder), now);
  }

  /**
   * Opts the delegated INBOX in, which is what makes accepting a share actually mirror
   * anything: {@code EmailFolderStorage.createFolder} writes every row opted OUT, on
   * purpose -- for a folder DISCOVERED in the user's own mailbox, nothing is mirrored
   * until the user asks. A shared mailbox's INBOX is the opposite case: the user just
   * asked, by accepting, and a share that mirrored nothing until a second click in a
   * settings screen that does not even list delegated folders would simply look broken.
   * <p>
   * The INBOX alone. Every other folder of the shared mailbox stays opted out, which is
   * the "INBOX only unless the delegate opts a folder in" rule of the sync budget.
   *
   * @param granteeUsername the grantee -- the rows' viewer
   * @param folder the registered delegated INBOX
   * @param now the opt-in stamp
   */
  private void enableDelegatedInboxSync(String granteeUsername, EmailFolder folder, Date now) {
    if (folder != null && folder.getId() != null && !folder.isSyncEnabled()) {
      emailFolderStorage.updateSyncEnabled(granteeUsername, folder.getId(), true, now);
    }
  }

  /**
   * Drops a share's folders from the delegate's registry, and the mail mirrored under
   * them with them: the keys are read before the rows go, and the
   * mailbox cache purges them on the event. The one way a share's folders are dropped --
   * revoke, leave, a disconnect, a withdrawal found on the server -- so no path can
   * leave the owner's mail in the delegate's database, where it would resurface as the
   * delegate's own once nothing marks it as shared any more.
   *
   * @param granteeUsername the delegate
   * @param delegationId the share
   */
  private void dropDelegatedFolders(String granteeUsername, long delegationId) {
    List<String> keys = emailFolderStorage.getDelegatedFolders(granteeUsername, delegationId).stream().map(EmailFolder::getKey).toList();
    emailFolderStorage.deleteDelegatedFolders(granteeUsername, delegationId);
    if (!keys.isEmpty() && eventPublisher != null) {
      eventPublisher.publishEvent(new DelegatedFoldersDroppedEvent(granteeUsername, keys));
    }
  }

  /**
   * Records that the server no longer grants a row's access -- and takes the owner's
   * consent to writing in her name off with it (EXO-90582): the folders dropped, then the
   * status written (see {@link #revoke} for the window between the two).
   *
   * @param delegation the row
   * @param status REVOKED or GONE
   * @return the row as it now stands
   */
  private EmailDelegation markRevoked(EmailDelegation delegation, DelegationStatus status) {
    boolean wasInUse = delegation.getStatus() == DelegationStatus.ACCEPTED;
    // The folders first (see revoke): a drop that fails leaves the share as it stands.
    dropDelegatedFolders(delegation.getGranteeId(), delegation.getId());
    EmailDelegation updated = writeEnded(delegation, status);
    if (wasInUse) {
      // Found gone by a reconciliation rather than by anybody's act: no notification
      // says so, but a grantee who counted this inbox in their badge must see it stop
      // counting (EXO-90546). No actor: the server decided.
      publish(EmailDelegationEventType.RIGHTS_CHANGED, null, updated);
    }
    return updated;
  }

  /**
   * The end of a share, written alone: the status, its instant and the badge opt-out --
   * a share taken up again must be chosen again to count in the badge, as a new one is
   * (plan 7.7). The row the caller holds was read before the server round trips, and the
   * grantee's own writes meanwhile (accept, the toggles, the activity stamp) stand. The
   * owner's consent to writing in her name goes with it (EXO-90582).
   *
   * @param delegation the row as the caller read it
   * @param status REVOKED or GONE
   * @return the row as it now stands; the caller's own, marked, when the row is gone
   */
  private EmailDelegation writeEnded(EmailDelegation delegation, DelegationStatus status) {
    EmailDelegation written = emailDelegationStorage.markRevoked(delegation.getId(), status);
    if (written == null) {
      delegation.setStatus(status);
      delegation.setRevokedDate(new Date());
      delegation.setBadgeIncluded(false);
      return withoutSendMode(delegation);
    }
    return withoutSendMode(written);
  }

  // ---------------------------------------------------------------------------------
  // Sessions and rows
  // ---------------------------------------------------------------------------------

  /**
   * The caller's connected setting.
   *
   * @param username the caller
   * @return the setting
   * @throws IllegalAccessException when the caller has no connected mailbox
   */
  private UserEmailSetting connectedSetting(String username) throws IllegalAccessException {
    UserEmailSetting setting = userEmailSettingService.getUserEmailSetting(username);
    if (setting == null || StringUtils.isBlank(setting.getEmailConnectorId()) || StringUtils.isBlank(setting.getEmailAddress())) {
      throw new IllegalAccessException("emailConnector.notConnected");
    }
    return setting;
  }

  /**
   * The preset a setting is bound to.
   *
   * @param setting the connected setting
   * @return the connector
   * @throws IllegalAccessException when the preset no longer exists
   */
  private EmailConnector connectorOf(UserEmailSetting setting) throws IllegalAccessException {
    EmailConnector connector = emailConnectorService.getEmailConnector(Long.parseLong(setting.getEmailConnectorId()));
    if (connector == null) {
      throw new IllegalAccessException("emailConnector.notConnected");
    }
    return connector;
  }

  /**
   * The caller's own session for the engine -- and the ONE place a session is built.
   * Its store opener is {@link UserEmailSettingService#connect(String, String)} with
   * the caller's own connector and username, the same call the sync makes; its HTTP
   * material is the caller's own, through the platform's credentials contract on the
   * channel the CardDAV sync uses. Nothing here can name anyone but the caller, which
   * is what lets the engine be handed the session without a second thought about
   * whose identity it acts under; a refusal the engine reports through the session
   * reaches the provider for the same connector and caller. Nothing is opened until an
   * engine asks; the try-with-resources at each call site closes what was.
   *
   * @param connector the caller's connector preset
   * @param username the caller
   * @param mailboxIdentifier the caller's own mailbox identifier
   * @return the session, to be closed by the caller
   */
  private MailboxAclSession session(EmailConnector connector, String username, String mailboxIdentifier) {
    String connectorId = String.valueOf(connector.getId());
    StoreOpener opener = () -> userEmailSettingService.connect(connectorId, username);
    HttpAuthorizationResolver http = emailCredentialsResolver == null ? null
                                                                                        : () -> emailCredentialsResolver.authorization(connector.getId(),
                                                                                                                                       connector.getAuthProviderName(),
                                                                                                                                       username);
    MailboxAclSession.MailCredentialsResolver mail =
                                                   emailCredentialsResolver == null ? null
                                                                                    : () -> MailboxAclSession.passwordAuthentication(emailCredentialsResolver.authenticator(connector.getId(),
                                                                                                                                                                            connector.getAuthProviderName(),
                                                                                                                                                                            username,
                                                                                                                                                                            ConnectorCredentialsChannel.IMAP));
    MailCredentialsRefusal refusal = emailCredentialsResolver == null ? null : new MailCredentialsRefusal() {
      @Override
      public void invalidate(ConnectorCredentialsChannel channel) {
        emailCredentialsResolver.invalidate(connector.getId(), connector.getAuthProviderName(), username, channel);
      }

      @Override
      public boolean retriesAfterRefusal() {
        return emailCredentialsResolver.retriesAfterRefusal(connector.getAuthProviderName());
      }
    };
    return new MailboxAclSession(connector, username, mailboxIdentifier, opener, http, mail, refusal);
  }

  /**
   * The caller's own session on their own connected mailbox, for a feature that acts on
   * the caller's mail server outside delegation (the automatic reply). Built by
   * {@link #session(EmailConnector, String, String)}, the one place a session is built,
   * so it carries the same invariant: it acts as the caller and nobody else. The caller
   * closes it.
   *
   * @param username the caller, resolved from the request's session
   * @return the session, nothing opened yet
   * @throws IllegalAccessException when the caller has no connected mailbox or its
   *           preset no longer exists
   */
  public MailboxAclSession openOwnSession(String username) throws IllegalAccessException {
    UserEmailSetting setting = connectedSetting(username);
    return session(connectorOf(setting), username, mailboxIdentifier(setting));
  }

  /**
   * Withdraws the caller's server-side subscription to a share they leave, where the
   * engine has one, and shrugs off a failure: the eXo-side leave has already happened
   * and the ACL was never eXo's to touch. A caller who has since disconnected their
   * own mailbox has no session and nothing to withdraw with.
   *
   * @param granteeUsername the caller
   * @param delegation the row being left
   */
  private void unsubscribeBestEffort(String granteeUsername, EmailDelegation delegation) {
    try {
      UserEmailSetting granteeSetting = connectedSetting(granteeUsername);
      EmailConnector connector = connectorOf(granteeSetting);
      if (!connector.getId().equals(delegation.getConnectorId())) {
        return;
      }
      MailboxAclEngine engine = aclEngineRegistry.engineFor(connector);
      try (MailboxAclSession session = session(connector, granteeUsername, mailboxIdentifier(granteeSetting))) {
        engine.unsubscribe(session, delegation.getOwnerMailbox());
      }
    } catch (IllegalAccessException | MailboxAclException e) {
      LOG.debug("Server-side subscription of {} to '{}' could not be withdrawn: {}",
                granteeUsername,
                delegation.getOwnerMailbox(),
                e.getMessage());
    }
  }

  /**
   * Refuses an operation on a server that cannot do it, with the probe's reason.
   *
   * @param capabilities the probe's answer
   * @throws MailboxAclException when unsupported
   */
  private void requireSupported(MailboxAclCapabilities capabilities) {
    if (!capabilities.supported()) {
      throw new MailboxAclException(capabilities.reasonCode() == null ? MailboxAclException.UNSUPPORTED : capabilities.reasonCode(),
                                    "probe: aclAdvertised=" + capabilities.aclAdvertised() + " namespaceAdvertised="
                                        + capabilities.namespaceAdvertised());
    }
  }

  /**
   * A row, as its grantee.
   *
   * @param granteeUsername the caller
   * @param id the row id
   * @return the row
   * @throws ObjectNotFoundException when no such row belongs to the caller as grantee
   */
  private EmailDelegation asGrantee(String granteeUsername, long id) throws ObjectNotFoundException {
    EmailDelegation delegation = emailDelegationStorage.getAsGrantee(granteeUsername, id);
    if (delegation == null) {
      throw new ObjectNotFoundException(NOT_FOUND_MESSAGE);
    }
    return delegation;
  }

  /**
   * A row, as its owner.
   *
   * @param ownerUsername the caller
   * @param id the row id
   * @return the row
   * @throws ObjectNotFoundException when no such row belongs to the caller as owner
   */
  private EmailDelegation asOwner(String ownerUsername, long id) throws ObjectNotFoundException {
    EmailDelegation delegation = emailDelegationStorage.getAsOwner(ownerUsername, id);
    if (delegation == null) {
      throw new ObjectNotFoundException(NOT_FOUND_MESSAGE);
    }
    return delegation;
  }

  /**
   * Makes a share's discovery due at the grantee's next pass, best-effort: the
   * owner's change has landed on the server and in the row by then, and
   * clearing a throttle's stamp must not turn it into an error -- at worst the grantee
   * waits for the quarter-hour.
   *
   * @param delegationId the share
   */
  private void markDiscoveryDue(long delegationId) {
    try {
      emailFolderStorage.markDiscoveryDue(delegationId);
    } catch (RuntimeException e) {
      LOG.warn("The discovery of shared mailbox {} could not be made due; its folders follow within the quarter-hour", delegationId, e);
    }
  }

  /**
   * Publishes a transition for the listeners (notifications, analytics) to react to.
   *
   * @param type the transition
   * @param actor whose action it was
   * @param delegation the row
   */
  private void publish(EmailDelegationEventType type, String actor, EmailDelegation delegation) {
    if (eventPublisher != null) {
      eventPublisher.publishEvent(new EmailDelegationEvent(type, actor, delegation));
    }
  }
}
