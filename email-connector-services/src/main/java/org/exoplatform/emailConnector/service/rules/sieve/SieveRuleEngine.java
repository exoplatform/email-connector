/**
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.service.rules.sieve;

import static org.exoplatform.emailConnector.service.rules.sieve.ExoSieveScript.SCRIPT_NAME;
import static org.exoplatform.emailConnector.service.rules.sieve.ExoSieveScript.WRAPPER_NAME;

import java.security.cert.CertificateException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.exception.MailboxAclException;
import org.exoplatform.emailConnector.exception.ServerRuleConflictException;
import org.exoplatform.emailConnector.exception.ServerRuleUnavailableException;
import org.exoplatform.emailConnector.exception.ServerRuleUnsupportedException;
import org.exoplatform.emailConnector.model.ForwardingSetting;
import org.exoplatform.emailConnector.model.HopRef;
import org.exoplatform.emailConnector.model.ReconcileReport;
import org.exoplatform.emailConnector.model.ServerAbsence;
import org.exoplatform.emailConnector.model.ServerForwarding;
import org.exoplatform.emailConnector.model.ServerRule;
import org.exoplatform.emailConnector.model.ServerRuleCapabilities;
import org.exoplatform.emailConnector.model.ServerRuleSet;
import org.exoplatform.emailConnector.model.ServerRulesState;
import org.exoplatform.emailConnector.model.ServerVacation;
import org.exoplatform.emailConnector.model.VacationSetting;
import org.exoplatform.emailConnector.model.VacationState;
import org.exoplatform.emailConnector.service.acl.MailboxAclSession;
import org.exoplatform.emailConnector.service.rules.ForwardingGuard;
import org.exoplatform.emailConnector.service.rules.ServerRuleEngine;
import org.exoplatform.emailConnector.constant.ServerRuleVocabularySource;
import org.exoplatform.emailConnector.model.SieveVacation;
import org.exoplatform.emailConnector.model.ServerRuleElementSupport;
import org.exoplatform.services.connector.credentials.ConnectorCredentialsException;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * The server-rule engine of a Sieve server (Stalwart, Dovecot/Pigeonhole), over
 * ManageSieve: the automatic reply is the vacation section of eXo's own script
 * {@value ExoSieveScript#SCRIPT_NAME}, the server rules its rules section; both are read
 * back from its self-describing header and published through the one-active-script
 * policy. Writing one section regenerates the other from the header, unchanged, so the
 * reply and the rules live side by side and neither write loses the other.
 * <p>
 * One authenticated conversation per verb, as the caller, with the IMAP channel's
 * material the session resolves. What the server holds is read, never assumed: the
 * reply's state comes from {@code LISTSCRIPTS} and eXo's header, a reply another client
 * manages is detected by the policy's token scan and named, never parsed.
 * <p>
 * The {@code :handle} of the reply is stable while it stays on, so editing the text
 * never answers a sender twice, and new each time it is switched on again (RFC 5230
 * §4.2). A reply switched off keeps its text in the header; while eXo's script is not
 * the one running, switching it off stores the script without activating anything, so no
 * wrapper is ever created around another client's script for a script that sends
 * nothing.
 * <p>
 * eXo's forward is a section of the same script, {@code redirect :copy} to one address,
 * and a rule may forward the same way. Every write of the script -- the reply's, a
 * rule's, the forward's -- is generated with the destinations the
 * {@link ForwardingGuard} authorizes for the caller, so the generator refuses a
 * {@code redirect} to any other address whatever the header read back from the server
 * holds; a server that does not advertise {@code copy}, or where one mail could meet
 * more redirects than it allows in one run, gets none.
 */
@Service
public class SieveRuleEngine implements ServerRuleEngine {

  private static final Log         LOG           = ExoLogger.getLogger(SieveRuleEngine.class);

  /** The engine name a preset selects. */
  public static final String       NAME          = "sieve";

  /** The prefix of every {@code :handle} eXo writes. */
  static final String              HANDLE_PREFIX = "exo-vacation-";

  /** The code of a rule eXo's script does not hold. */
  public static final String       RULE_NOT_FOUND = "emailConnector.rules.notFound";

  private final ManageSieveConnector manageSieveConnector;

  private final SieveScriptPolicy  policy;

  /** Who may forward where; null only in a test that writes no forward. */
  private final ForwardingGuard    forwardingGuard;

  /** The clock the handles are taken from; a test fixes it. */
  private Clock                    clock         = Clock.systemUTC();

  /**
   * The engine over the shared Sieve foundation.
   *
   * @param manageSieveConnector opens authenticated conversations
   * @param policy the one-active-script policy
   */
  public SieveRuleEngine(ManageSieveConnector manageSieveConnector, SieveScriptPolicy policy) {
    this(manageSieveConnector, policy, null);
  }

  /**
   * The engine over the shared Sieve foundation, with the forwarding checks every
   * generated {@code redirect} goes through.
   *
   * @param manageSieveConnector opens authenticated conversations
   * @param policy the one-active-script policy
   * @param forwardingGuard who may forward where; null authorizes no destination
   */
  @Autowired
  public SieveRuleEngine(ManageSieveConnector manageSieveConnector, SieveScriptPolicy policy, ForwardingGuard forwardingGuard) {
    this.manageSieveConnector = manageSieveConnector;
    this.policy = policy;
    this.forwardingGuard = forwardingGuard;
  }

  /**
   * Replaces the clock the handles are taken from.
   *
   * @param newClock the clock
   */
  void setClock(Clock newClock) {
    this.clock = newClock;
  }

  /**
   * The engine's name.
   *
   * @return {@value #NAME}
   */
  @Override
  public String getName() {
    return NAME;
  }

  /**
   * What the server can do, from the capabilities it re-issued after TLS, and whether
   * another client's script is active. A server without {@code STARTTLS} or SASL
   * {@code PLAIN} is answered unsupported rather than failed: eXo never talks to it.
   *
   * @param session the caller's own session
   * @return the capabilities
   * @throws ServerRuleUnavailableException when the server cannot be used
   */
  @Override
  public ServerRuleCapabilities probe(MailboxAclSession session) throws ServerRuleUnavailableException {
    ManageSieveClient client;
    try {
      client = open(session);
    } catch (ServerRuleUnavailableException e) {
      if (ServerRuleUnavailableException.SERVER_UNSUPPORTED.equals(e.getMessage())) {
        return ServerRuleCapabilities.unsupported(ServerRuleUnavailableException.SERVER_UNSUPPORTED, ServerRuleVocabularySource.DYNAMIC);
      }
      throw e;
    }
    try {
      ServerRuleCapabilities capabilities = SieveCapabilityDerivation.derive(client.getCapabilities());
      String active = SieveScriptPolicy.activeScript(client.listScripts());
      return capabilities.withPublishConflict(active != null && !SieveScriptPolicy.isOwn(active));
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Reads the reply as the server holds it.
   *
   * @param session the caller's own session
   * @return what the server holds
   * @throws ServerRuleUnavailableException when the server cannot be used
   */
  @Override
  public ServerVacation readVacation(MailboxAclSession session) throws ServerRuleUnavailableException {
    ManageSieveClient client = open(session);
    try {
      return read(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Writes the reply into eXo's script and publishes it, then reads back what the server
   * holds.
   *
   * @param session the caller's own session
   * @param vacation the reply, validated by the caller
   * @param days the minimum number of days between two replies to one sender
   * @param expectedScriptHash the hash of eXo's script as eXo last wrote it, or null to
   *          overwrite it whatever it holds -- as long as eXo can read it
   * @return what the server holds after the write
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, eXo's script changed
   *           outside eXo, or ({@link ServerRuleConflictException#UNREADABLE}) eXo's script
   *           cannot be read as eXo's, even with a null hash; nothing was written
   * @throws ServerRuleUnsupportedException when the server lacks {@code vacation}, or the
   *           date extensions a window needs
   */
  @Override
  public ServerVacation writeVacation(MailboxAclSession session,
                                      VacationSetting vacation,
                                      int days,
                                      String expectedScriptHash) throws ServerRuleUnavailableException,
                                                                 ServerRuleConflictException,
                                                                 ServerRuleUnsupportedException {
    ManageSieveClient client = open(session);
    try {
      requireSupported(client, vacation);
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = ExoSieveScript.empty();
      boolean hasExo = SieveScriptPolicy.exists(scripts, SCRIPT_NAME);
      if (hasExo) {
        String text = client.getScript(SCRIPT_NAME);
        Optional<ExoSieveScript> parsed = ExoSieveScript.parse(text);
        // A header eXo cannot read is never written over, even on "Re-publish": the rules
        // it holds could not be written back, and a reply-only script would drop them.
        // The user repairs or deletes it in their mail client, as for the rules.
        if (parsed.isEmpty()) {
          throw new ServerRuleConflictException(ServerRuleConflictException.UNREADABLE, SCRIPT_NAME);
        }
        if (expectedScriptHash != null && !expectedScriptHash.equals(ExoSieveScript.sha256(text))) {
          throw new ServerRuleConflictException(ServerRuleConflictException.MODIFIED_OUTSIDE, SCRIPT_NAME);
        }
        // The rules the header holds are regenerated as they are: the reply's write
        // keeps them, byte for byte.
        base = parsed.get();
      }
      ExoSieveScript script = authorize(session,
                                        client,
                                        base.withVacation(toVacation(vacation, days, base.getVacation().orElse(null))),
                                        hasExo ? vouched(session, client, base) : null);
      String active = SieveScriptPolicy.activeScript(scripts);
      if (vacation.isEnabled() || SCRIPT_NAME.equals(active) || WRAPPER_NAME.equals(active)) {
        policy.publish(client, script);
      } else if (hasExo) {
        policy.store(client, script);
      }
      return read(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * The rules of eXo's script, and where they stand: running as eXo wrote them, stored
   * but not run (another client activated its own script), or a script eXo cannot read
   * as its own.
   *
   * @param session the caller's own session
   * @return the rules
   * @throws ServerRuleUnavailableException when the server cannot be used
   */
  @Override
  public ServerRuleSet listRules(MailboxAclSession session) throws ServerRuleUnavailableException {
    ManageSieveClient client = open(session);
    try {
      return readRules(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Creates or replaces one rule in eXo's script, keeps everything else the script holds,
   * and publishes.
   *
   * @param session the caller's own session
   * @param rule the rule, folders resolved
   * @param expectedScriptHash the hash of eXo's script as eXo last wrote it, or null to
   *          overwrite it whatever it holds
   * @return the rules after the write
   * @throws ObjectNotFoundException when the rule names a reference eXo's script does
   *           not hold
   * @throws IllegalArgumentException when the rule, or the rule it replaces, is a hop
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, or eXo's script changed
   *           outside eXo; nothing was written
   * @throws ServerRuleUnsupportedException when the server lacks an extension the rule
   *           needs, but for a rule only switched off, which nothing runs
   */
  @Override
  public ServerRuleSet saveRule(MailboxAclSession session,
                                ServerRule rule,
                                String expectedScriptHash) throws ObjectNotFoundException,
                                                           ServerRuleUnavailableException,
                                                           ServerRuleConflictException,
                                                           ServerRuleUnsupportedException {
    ServerRule validated = rule.validated();
    ManageSieveClient client = open(session);
    try {
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = current(client, scripts, expectedScriptHash);
      List<ServerRule> rules = new ArrayList<>(base.getRules());
      String ref = validated.ref() == null ? nextRef(rules) : validated.ref();
      int index = indexOf(rules, ref);
      if (index < 0 && validated.ref() != null) {
        throw new ObjectNotFoundException(RULE_NOT_FOUND);
      }
      if (validated.isHop() || index >= 0 && rules.get(index).isHop()) {
        // Hops are the server half of eXo's own rules: written by reconciliation only.
        throw new IllegalArgumentException(ServerRule.INVALID_ACTION);
      }
      if (validated.enabled() || index < 0 || !doesTheSame(validated, rules.get(index))) {
        requireSupported(client, validated);
      }
      if (index < 0) {
        rules.add(validated.withRef(ref));
      } else {
        rules.set(index, validated.withRef(ref));
      }
      writeRules(session, client, scripts, base.withRules(rules), vouched(session, client, base));
      return readRules(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Removes one rule from eXo's script, keeps everything else, and publishes.
   *
   * @param session the caller's own session
   * @param ref the rule's reference
   * @param expectedScriptHash as for {@link #saveRule}
   * @return the rules after the write
   * @throws ObjectNotFoundException when eXo's script holds no such rule
   * @throws IllegalArgumentException when the rule is a hop, which only reconciliation
   *           removes
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, or eXo's script changed
   *           outside eXo; nothing was written
   */
  @Override
  public ServerRuleSet deleteRule(MailboxAclSession session,
                                  String ref,
                                  String expectedScriptHash) throws ObjectNotFoundException,
                                                             ServerRuleUnavailableException,
                                                             ServerRuleConflictException,
                                                             ServerRuleUnsupportedException {
    ManageSieveClient client = open(session);
    try {
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = current(client, scripts, expectedScriptHash);
      List<ServerRule> rules = new ArrayList<>(base.getRules());
      int index = indexOf(rules, ref);
      if (index < 0) {
        throw new ObjectNotFoundException(RULE_NOT_FOUND);
      }
      if (rules.get(index).isHop()) {
        // Hops are the server half of eXo's own rules: removed by reconciliation only.
        throw new IllegalArgumentException(ServerRule.INVALID_ACTION);
      }
      rules.remove(index);
      writeRules(session, client, scripts, base.withRules(rules), vouched(session, client, base));
      return readRules(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Writes eXo's script as its header holds it, and makes the server run it.
   *
   * @param session the caller's own session
   * @param expectedScriptHash as for {@link #saveRule}
   * @return the rules after the write
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, or eXo's script changed
   *           outside eXo; nothing was written
   */
  @Override
  public ServerRuleSet publishRules(MailboxAclSession session,
                                    String expectedScriptHash) throws ServerRuleUnavailableException,
                                                               ServerRuleConflictException,
                                                               ServerRuleUnsupportedException {
    ManageSieveClient client = open(session);
    try {
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = current(client, scripts, expectedScriptHash);
      policy.publish(client, authorize(session, client, base, vouched(session, client, base)));
      return readRules(client);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * Makes eXo's script hold exactly the given hops: each missing or different one is
   * written, each hop no longer given is removed, every other rule is kept in its place.
   * Nothing is written when nothing differs.
   *
   * @param session the caller's own session
   * @param hops the hops eXo's rules need
   * @param expectedScriptHash as for {@link #saveRule}
   * @return what was done, and the rules afterwards
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, or eXo's script changed
   *           outside eXo; nothing was written
   * @throws ServerRuleUnsupportedException when the server lacks {@code imap4flags}
   */
  @Override
  public ReconcileReport reconcile(MailboxAclSession session,
                                   List<HopRef> hops,
                                   String expectedScriptHash) throws ServerRuleUnavailableException,
                                                              ServerRuleConflictException,
                                                              ServerRuleUnsupportedException {
    return reconcile(session, hops, null, null, expectedScriptHash);
  }

  /**
   * Makes eXo's script hold exactly the given hops, and in the same one write appends a
   * user's rule or removes one: a filter that changes where it runs is swapped in one
   * PUTSCRIPT, so the server never holds both halves, nor neither. Every other rule is
   * kept in its place; nothing is written when nothing differs.
   *
   * @param session the caller's own session
   * @param hops the hops eXo's rules need
   * @param added a user's rule to append under a new reference, its folders resolved;
   *          null for none
   * @param droppedRef the reference of a user's rule to remove; null for none, and one
   *          the script no longer holds removes nothing
   * @param expectedScriptHash as for {@link #saveRule}
   * @return what was done, and the rules afterwards
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when the policy refuses, or eXo's script changed
   *           outside eXo; nothing was written
   * @throws ServerRuleUnsupportedException when the server lacks {@code imap4flags}, or
   *           an extension the added rule needs
   */
  @Override
  public ReconcileReport reconcile(MailboxAclSession session,
                                   List<HopRef> hops,
                                   ServerRule added,
                                   String droppedRef,
                                   String expectedScriptHash) throws ServerRuleUnavailableException,
                                                              ServerRuleConflictException,
                                                              ServerRuleUnsupportedException {
    Map<String, ServerRule> wanted = new LinkedHashMap<>();
    for (HopRef hop : hops == null ? List.<HopRef> of() : hops) {
      ServerRule rule = hop.toRule().validated();
      if (rule.ref() == null) {
        throw new IllegalArgumentException(ServerRule.INVALID);
      }
      wanted.put(rule.ref(), rule);
    }
    ServerRule addedRule = added == null ? null : added.validated();
    if (addedRule != null && addedRule.isHop()) {
      // Hops are the server half of eXo's own rules: never added as a user's rule.
      throw new IllegalArgumentException(ServerRule.INVALID_ACTION);
    }
    ManageSieveClient client = open(session);
    try {
      for (ServerRule rule : wanted.values()) {
        requireSupported(client, rule);
      }
      if (addedRule != null) {
        requireSupported(client, addedRule);
      }
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = current(client, scripts, expectedScriptHash);
      List<ServerRule> rules = new ArrayList<>();
      List<String> published = new ArrayList<>();
      List<String> removed = new ArrayList<>();
      for (ServerRule existing : base.getRules()) {
        ServerRule hop = wanted.remove(existing.ref());
        if (hop != null && !existing.isHop()) {
          // A user's rule under a hop's name: never replaced by a reconciliation.
          throw new IllegalArgumentException(ServerRule.INVALID);
        }
        if (hop != null) {
          rules.add(hop);
          if (!hop.equals(existing)) {
            published.add(hop.ref());
          }
        } else if (existing.isHop() || existing.ref().equals(droppedRef)) {
          removed.add(existing.ref());
        } else {
          rules.add(existing);
        }
      }
      for (ServerRule hop : wanted.values()) {
        rules.add(hop);
        published.add(hop.ref());
      }
      if (addedRule != null) {
        String ref = nextRef(base.getRules());
        rules.add(addedRule.withRef(ref));
        published.add(ref);
      }
      if (!published.isEmpty() || !removed.isEmpty()) {
        writeRules(session, client, scripts, base.withRules(rules), vouched(session, client, base));
      }
      return new ReconcileReport(published, removed, readRules(client));
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * eXo's script as the server holds it, when eXo can vouch for it: its text is exactly
   * the one eXo last wrote, by the hash the {@link ForwardingGuard} keeps in the global
   * settings. Only then may a write carry its forwards on. Read only when it forwards.
   *
   * @param session the caller's own session
   * @param client the client
   * @param base the model read from eXo's script
   * @return the model, or null when it forwards nothing or eXo cannot vouch for it
   * @throws ManageSieveException when the script cannot be read
   */
  private ExoSieveScript vouched(MailboxAclSession session, ManageSieveClient client, ExoSieveScript base) throws ManageSieveException {
    if (base == null || !base.emitsRedirect() || forwardingGuard == null) {
      return null;
    }
    String written = forwardingGuard.lastWrittenScriptHash(session.username());
    return written != null && written.equals(ExoSieveScript.sha256(client.getScript(SCRIPT_NAME))) ? base : null;
  }

  /**
   * eXo's script as the server holds it, after the "changed outside eXo" check: its model,
   * or an empty one when there is none yet. A script whose header eXo cannot read is never
   * written over from the rules, even on "Re-publish": what it held -- the automatic reply
   * included -- could not be written back, and an empty script would erase it.
   *
   * @param client the client
   * @param scripts the account's scripts
   * @param expectedScriptHash the hash eXo last wrote, or null to skip the check
   * @return the model to write from
   * @throws ManageSieveException when the script cannot be read
   * @throws ServerRuleConflictException when eXo's script is not what eXo last wrote, or
   *           cannot be read as eXo's
   */
  private ExoSieveScript current(ManageSieveClient client,
                                 List<SieveScriptInfo> scripts,
                                 String expectedScriptHash) throws ManageSieveException, ServerRuleConflictException {
    if (!SieveScriptPolicy.exists(scripts, SCRIPT_NAME)) {
      return ExoSieveScript.empty();
    }
    String text = client.getScript(SCRIPT_NAME);
    Optional<ExoSieveScript> parsed = ExoSieveScript.parse(text);
    if (parsed.isEmpty() || expectedScriptHash != null && !expectedScriptHash.equals(ExoSieveScript.sha256(text))) {
      throw new ServerRuleConflictException(ServerRuleConflictException.MODIFIED_OUTSIDE, SCRIPT_NAME);
    }
    return parsed.orElse(ExoSieveScript.empty());
  }

  /**
   * Writes a script whose rules or forward changed: published -- stored, and made to run
   * through the policy -- when it runs something or eXo's script is the one the server
   * runs; stored only otherwise, so that saving a disabled rule never activates anything.
   * The script is generated with the destinations the caller may forward to.
   *
   * @param session the caller's own session
   * @param client the client
   * @param scripts the account's scripts, as read before the write
   * @param script the script to write
   * @param verifiedBase eXo's script as the server holds it, when it is the one eXo last
   *          wrote ({@link #vouched}); null otherwise
   * @throws ManageSieveException when a command fails
   * @throws ServerRuleConflictException when the policy refuses; nothing was written
   * @throws ServerRuleUnsupportedException when the script forwards and the server would
   *           not keep a copy, or allows fewer redirects per run than it holds
   */
  private void writeRules(MailboxAclSession session,
                          ManageSieveClient client,
                          List<SieveScriptInfo> scripts,
                          ExoSieveScript script,
                          ExoSieveScript verifiedBase) throws ManageSieveException,
                                                       ServerRuleConflictException,
                                                       ServerRuleUnsupportedException {
    ExoSieveScript authorized = authorize(session, client, script, verifiedBase);
    String active = SieveScriptPolicy.activeScript(scripts);
    if (authorized.emitsRules() || authorized.emitsVacation() || authorized.emitsRedirect() || SieveScriptPolicy.isOwn(active)) {
      policy.publish(client, authorized);
    } else {
      policy.store(client, authorized);
    }
  }

  /**
   * The script as it may be generated for this write: with the destinations the caller
   * may forward to, from the {@link ForwardingGuard} -- every {@code redirect} the
   * generator writes must be one of them -- after checking that the server keeps a copy
   * of a forwarded mail and allows as many redirects in one run as one mail could meet.
   * A script that forwards nothing is returned as it is.
   * <p>
   * A destination the script already held, when that script is exactly the one eXo last
   * wrote, stays allowed: a write that only keeps, switches off or removes a forward --
   * the reply's save, a rule's deletion, the forward's removal -- never fails because the
   * destination has since left the allowed domains or the confirmed ones, which would
   * leave the forward running and nothing able to remove it. Whether eXo wrote it is the
   * hash the {@link ForwardingGuard} keeps where the user cannot write, never the one the
   * reply and the rules compare with.
   *
   * @param session the caller's own session
   * @param client the client, its capabilities read after TLS
   * @param script the script
   * @param verifiedBase eXo's script as the server holds it, when it is the one eXo last
   *          wrote ({@link #vouched}); null otherwise
   * @return the script, allowed to forward to the caller's authorized destinations, and
   *         those the verified script already held, only
   * @throws ServerRuleUnsupportedException {@value ServerRuleUnsupportedException#FORWARDING_UNSUPPORTED}
   *           without {@code copy},
   *           {@value ServerRuleUnsupportedException#TOO_MANY_REDIRECTS} beyond the
   *           server's limit
   */
  ExoSieveScript authorize(MailboxAclSession session,
                           ManageSieveClient client,
                           ExoSieveScript script,
                           ExoSieveScript verifiedBase) throws ServerRuleUnsupportedException {
    if (!script.emitsRedirect()) {
      return script;
    }
    ManageSieveCapabilities capabilities = client.getCapabilities();
    if (!capabilities.hasExtension(SieveRulesSection.COPY_EXTENSION)) {
      throw new ServerRuleUnsupportedException(ServerRuleUnsupportedException.FORWARDING_UNSUPPORTED);
    }
    if (script.redirectCount() > capabilities.redirectLimit()) {
      throw new ServerRuleUnsupportedException(ServerRuleUnsupportedException.TOO_MANY_REDIRECTS);
    }
    Set<String> allowed = new HashSet<>(forwardingGuard == null ? Set.of() : forwardingGuard.authorizedDestinations(session));
    if (verifiedBase != null) {
      allowed.addAll(verifiedBase.redirectDestinations());
    }
    return script.withAuthorizedRedirects(allowed);
  }

  /**
   * Sets, changes or removes eXo's forward -- the forward section of eXo's script, a copy
   * of every mail to one address -- keeping the reply and the rules as the header holds
   * them, and publishes. Removing a forward that is not there writes nothing.
   *
   * @param session the caller's own session
   * @param destination the address, normalised; null to remove the forward
   * @param expectedScriptHash the hash of eXo's script as eXo last wrote it, or null to
   *          overwrite it whatever it holds, as long as eXo can read it
   * @return the forward after the write, and the script's hash
   * @throws ServerRuleUnavailableException when the server cannot be used
   * @throws ServerRuleConflictException when another client's script may forward too
   *           ({@link ServerRuleConflictException#FORWARDED_ELSEWHERE}), the policy
   *           refuses, or eXo's script changed outside eXo; nothing was written
   * @throws ServerRuleUnsupportedException when the server would not keep a copy, or
   *           allows fewer redirects in one run than one mail could then meet
   */
  @Override
  public ServerForwarding writeForwarding(MailboxAclSession session,
                                          String destination,
                                          String expectedScriptHash) throws ServerRuleUnavailableException,
                                                                     ServerRuleConflictException,
                                                                     ServerRuleUnsupportedException {
    ManageSieveClient client = open(session);
    try {
      if (destination != null
          && !SieveCapabilityDerivation.derive(client.getCapabilities()).isSupported(ServerRuleCapabilities.FORWARDING_WRITE)) {
        throw new ServerRuleUnsupportedException(ServerRuleUnsupportedException.FORWARDING_UNSUPPORTED);
      }
      List<SieveScriptInfo> scripts = client.listScripts();
      ExoSieveScript base = current(client, scripts, expectedScriptHash);
      boolean wrote = destination != null || base.getForward().isPresent();
      if (wrote) {
        writeRules(session, client, scripts, base.withForward(destination), vouched(session, client, base));
      }
      Lookup lookup = lookup(client, client.listScripts());
      // Read back in the same conversation, the text is the one eXo just wrote: the
      // caller records its hash once this answer is back.
      return new ServerForwarding(forwarding(session, client, lookup, wrote ? lookup.exoHash() : null), lookup.exoHash());
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * The rules as {@code LISTSCRIPTS} and eXo's header say, on an open conversation.
   *
   * @param client the client
   * @return the rules and where they stand
   * @throws ManageSieveException when a command fails
   */
  ServerRuleSet readRules(ManageSieveClient client) throws ManageSieveException {
    List<SieveScriptInfo> scripts = client.listScripts();
    String active = SieveScriptPolicy.activeScript(scripts);
    boolean hasExo = SieveScriptPolicy.exists(scripts, SCRIPT_NAME);
    if (!hasExo) {
      return new ServerRuleSet(List.of(), ServerRulesState.NONE, SieveScriptPolicy.isOwn(active) ? null : active, null);
    }
    String text = client.getScript(SCRIPT_NAME);
    String hash = ExoSieveScript.sha256(text);
    Optional<ExoSieveScript> exo = ExoSieveScript.parse(text);
    List<ServerRule> rules = exo.map(ExoSieveScript::getRules).orElse(List.of());
    if (exo.isEmpty()) {
      return new ServerRuleSet(rules, ServerRulesState.UNREADABLE, null, hash);
    }
    if (SCRIPT_NAME.equals(active)) {
      return new ServerRuleSet(rules, ServerRulesState.OWN, null, hash);
    }
    if (WRAPPER_NAME.equals(active)) {
      try {
        String wrapped = SieveScriptPolicy.wrappedScript(client.getScript(WRAPPER_NAME));
        if (SieveScriptPolicy.exists(scripts, wrapped)) {
          return new ServerRuleSet(rules, ServerRulesState.OWN, wrapped, hash);
        }
        // The wrapper includes a script that is gone: it fails at delivery, nothing runs.
        return new ServerRuleSet(rules, ServerRulesState.INACTIVE, null, hash);
      } catch (ServerRuleConflictException e) {
        return new ServerRuleSet(rules, ServerRulesState.MODIFIED, WRAPPER_NAME, hash);
      }
    }
    return new ServerRuleSet(rules, ServerRulesState.INACTIVE, active, hash);
  }

  /**
   * @param rule a rule to write
   * @param stored the rule it replaces
   * @return whether both have the same conditions and actions
   */
  private static boolean doesTheSame(ServerRule rule, ServerRule stored) {
    return rule.matchAll() == stored.matchAll() && rule.conditions().equals(stored.conditions())
        && rule.actions().equals(stored.actions());
  }

  /**
   * Refuses a rule this server cannot run: a condition or an action whose extension it
   * does not advertise.
   *
   * @param client the client
   * @param rule the rule, validated
   * @throws ServerRuleUnsupportedException with the element's reason when it cannot
   */
  private static void requireSupported(ManageSieveClient client, ServerRule rule) throws ServerRuleUnsupportedException {
    ServerRuleCapabilities capabilities = SieveCapabilityDerivation.derive(client.getCapabilities());
    List<String> elements = new ArrayList<>();
    rule.conditions().forEach(condition -> elements.add(condition.field()));
    rule.actions().forEach(action -> elements.add(action.type()));
    for (String element : elements) {
      if (!capabilities.isSupported(element)) {
        ServerRuleElementSupport support = capabilities.elements().get(element);
        String reason = support == null || support.reasonKey() == null ? capabilities.reasonCode() : support.reasonKey();
        throw new ServerRuleUnsupportedException(reason == null ? ServerRuleUnsupportedException.RULES_UNSUPPORTED : reason);
      }
    }
  }

  /**
   * The next free numeric reference: one more than the largest numeric one in use.
   *
   * @param rules the rules
   * @return the reference
   */
  static String nextRef(List<ServerRule> rules) {
    long max = 0;
    for (ServerRule rule : rules) {
      String ref = rule.ref();
      if (ref != null && ref.matches("[0-9]{1,15}")) {
        max = Math.max(max, Long.parseLong(ref));
      }
    }
    return String.valueOf(max + 1);
  }

  /**
   * Where a reference is in the list.
   *
   * @param rules the rules
   * @param ref the reference
   * @return the index, or -1
   */
  private static int indexOf(List<ServerRule> rules, String ref) {
    for (int i = 0; i < rules.size(); i++) {
      if (rules.get(i).ref().equals(ref)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Whether the caller's mail is, or may be, forwarded, as far as ManageSieve lets eXo
   * see, in one conversation: eXo's own forward and the rules of eXo's that forward, read
   * from eXo's header while the server runs eXo's script; otherwise, or beside them, the
   * script another client manages that runs at delivery, and the personal scripts it
   * includes (one level), scanned for {@code redirect} and {@code notify}. A hit, or a
   * script that cannot be read far enough, answers "a forward may be configured by this
   * script"; its destinations are never read out of it. Only {@code LISTSCRIPTS} and
   * {@code GETSCRIPT} are issued -- nothing is written.
   *
   * @param session the caller's own session
   * @return eXo's forward, {@link ForwardingSetting#mayForwardByScript(String)} naming
   *         the other script, or {@link ForwardingSetting#none()}; with eXo's rules that
   *         forward
   * @throws ServerRuleUnavailableException when the server cannot be used
   */
  @Override
  public ForwardingSetting readForwarding(MailboxAclSession session) throws ServerRuleUnavailableException {
    ManageSieveClient client = open(session);
    try {
      return forwarding(session, client, lookup(client, client.listScripts()), null);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * The reply and the forward in one conversation: one {@code LISTSCRIPTS}, one read of
   * eXo's script and of its wrapper, shared by both answers.
   *
   * @param session the caller's own session
   * @param zone not used: eXo's header holds the reply's days and zone
   * @param withForwarding whether to read the forward too
   * @return the reply, and the forward or null
   * @throws ServerRuleUnavailableException when the server cannot be used
   */
  @Override
  public ServerAbsence readAbsence(MailboxAclSession session,
                                   ZoneId zone,
                                   boolean withForwarding) throws ServerRuleUnavailableException {
    ManageSieveClient client = open(session);
    try {
      Lookup lookup = lookup(client, client.listScripts());
      return new ServerAbsence(vacation(client, lookup), withForwarding ? forwarding(session, client, lookup, null) : null);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } finally {
      client.logout();
    }
  }

  /**
   * The forward on an open conversation, from one lookup of the account.
   *
   * @param session the caller's own session
   * @param client the client
   * @param lookup what runs at delivery
   * @param justWritten the hash of the text eXo wrote in this conversation, or null
   * @return the forward
   * @throws ManageSieveException when a script cannot be read
   */
  private ForwardingSetting forwarding(MailboxAclSession session,
                                       ManageSieveClient client,
                                       Lookup lookup,
                                       String justWritten) throws ManageSieveException {
    String foreign = lookup.forwardScanTarget();
    boolean foreignMayForward = foreign != null && policy.mayCarryRedirect(client, lookup.scripts(), foreign);
    ExoSieveScript exo = lookup.exo().orElse(null);
    if (lookup.exoRuns() && !lookup.exoHash().equals(justWritten) && exoEditedToForward(session, client, lookup)) {
      // eXo's own script was edited outside eXo and may send mail elsewhere: a forward
      // eXo did not set, named after eXo's script.
      return exo != null && exo.getForward().isPresent() ? ForwardingSetting.exoForward(exo.getForward().get(), SCRIPT_NAME)
                                                         : ForwardingSetting.mayForwardByScript(SCRIPT_NAME);
    }
    if (exo == null || !lookup.exoRuns()) {
      return foreignMayForward ? ForwardingSetting.mayForwardByScript(foreign) : ForwardingSetting.none();
    }
    List<ForwardingSetting.RuleForward> ruleForwards = new ArrayList<>();
    for (ServerRule rule : exo.getRules()) {
      if (rule.enabled()) {
        rule.forwardDestinations().forEach(to -> ruleForwards.add(new ForwardingSetting.RuleForward(rule.name(), to)));
      }
    }
    ForwardingSetting answer;
    if (exo.getForward().isPresent()) {
      answer = ForwardingSetting.exoForward(exo.getForward().get(), foreignMayForward ? foreign : null);
    } else {
      answer = foreignMayForward ? ForwardingSetting.mayForwardByScript(foreign) : ForwardingSetting.none();
    }
    return answer.withRuleForwards(ruleForwards);
  }

  /**
   * Whether eXo's own script was edited outside eXo into something that may send mail
   * elsewhere: its text is not the one eXo last wrote -- by the hash the
   * {@link ForwardingGuard} keeps in the global settings, which the user cannot write --
   * and the script, or a personal script it includes, holds {@code redirect} or
   * {@code notify}. The header alone is never trusted to say what the script forwards: a
   * header forged to forward, over the text eXo would generate from it, is not the text
   * eXo wrote. A script without that record -- eXo never wrote it since it can forward --
   * is not eXo's when its header forwards, and is compared with what its header
   * generates otherwise.
   *
   * @param session the caller's own session
   * @param client the client
   * @param lookup what runs at delivery
   * @return true when eXo's script may forward where eXo did not set
   * @throws ManageSieveException when a script cannot be read
   */
  private boolean exoEditedToForward(MailboxAclSession session, ManageSieveClient client, Lookup lookup) throws ManageSieveException {
    if (lookup.exoText() == null) {
      return false;
    }
    String written = forwardingGuard == null ? null : forwardingGuard.lastWrittenScriptHash(session.username());
    if (written != null) {
      if (written.equals(lookup.exoHash())) {
        return false;
      }
    } else if (lookup.exo().isPresent() && !lookup.exo().get().emitsRedirect()) {
      // No record: eXo never wrote this script since it forwards, so a header that
      // forwards is not eXo's; one that forwards nothing is compared with its text.
      ExoSieveScript exo = lookup.exo().get();
      try {
        if (exo.withAuthorizedRedirects(exo.redirectDestinations()).toScript(client.getCapabilities()).equals(lookup.exoText())) {
          return false;
        }
      } catch (RuntimeException e) {
        LOG.debug("eXo's script cannot be generated again from its header: {}", e.getMessage());
      }
    }
    return policy.mayCarryRedirect(client, lookup.scripts(), SCRIPT_NAME);
  }


  /**
   * What runs at delivery for the caller, read once per conversation: the scripts, eXo's
   * script and whether the server runs it, the other client's script the reply is
   * compared with, and whether eXo's wrapper was edited outside eXo.
   *
   * @param scripts the account's scripts
   * @param exoText the text of eXo's script, null when there is none
   * @param exo eXo's model, empty when there is none or it cannot be read
   * @param exoRuns whether the server runs eXo's script, alone or through the wrapper
   * @param foreign the other client's script that runs at delivery, empty for a script
   *          without a name; null when none
   * @param wrapperModified whether eXo's wrapper no longer reads as eXo's
   */
  record Lookup(List<SieveScriptInfo> scripts,
                String exoText,
                Optional<ExoSieveScript> exo,
                boolean exoRuns,
                String foreign,
                boolean wrapperModified) {

    /**
     * The hash of eXo's script as the server holds it.
     *
     * @return the hash, or null when there is no script
     */
    String exoHash() {
      return exoText == null ? null : ExoSieveScript.sha256(exoText);
    }

    /**
     * The script a forward is looked for in: the other client's, or eXo's wrapper once it
     * no longer reads as eXo's -- whatever it holds now is scanned as another client's.
     *
     * @return its name, or null when only eXo's script runs, or nothing does
     */
    String forwardScanTarget() {
      return wrapperModified ? WRAPPER_NAME : foreign;
    }
  }

  /**
   * Reads what runs at delivery for the caller: one {@code GETSCRIPT} of eXo's script
   * and, when eXo's wrapper is active, one of the wrapper.
   *
   * @param client the client
   * @param scripts the account's scripts, as {@code LISTSCRIPTS} answered
   * @return the lookup
   * @throws ManageSieveException when a script cannot be read
   */
  static Lookup lookup(ManageSieveClient client, List<SieveScriptInfo> scripts) throws ManageSieveException {
    String active = SieveScriptPolicy.activeScript(scripts);
    boolean hasExo = SieveScriptPolicy.exists(scripts, SCRIPT_NAME);
    String exoText = hasExo ? client.getScript(SCRIPT_NAME) : null;
    boolean exoRuns = hasExo && SCRIPT_NAME.equals(active);
    boolean wrapperModified = false;
    String foreign = null;
    if (WRAPPER_NAME.equals(active)) {
      try {
        String wrapped = SieveScriptPolicy.wrappedScript(client.getScript(WRAPPER_NAME));
        if (SieveScriptPolicy.exists(scripts, wrapped)) {
          foreign = wrapped;
          exoRuns = hasExo;
        }
        // Otherwise the wrapper includes a script that is gone: it fails at delivery and
        // nothing runs, so eXo's script reads as not running.
      } catch (ServerRuleConflictException e) {
        wrapperModified = true;
      }
    } else if (active != null && !exoRuns) {
      foreign = active;
    }
    return new Lookup(scripts, exoText, ExoSieveScript.parse(exoText), exoRuns, foreign, wrapperModified);
  }

  /**
   * The reply as {@code LISTSCRIPTS} and eXo's header say, on an open conversation.
   *
   * @param client the client
   * @return what the server holds
   * @throws ManageSieveException when a command fails
   */
  ServerVacation read(ManageSieveClient client) throws ManageSieveException {
    return vacation(client, lookup(client, client.listScripts()));
  }

  /**
   * The reply on an open conversation, from one lookup of the account.
   *
   * @param client the client
   * @param lookup what runs at delivery
   * @return what the server holds
   * @throws ManageSieveException when a script cannot be read
   */
  private ServerVacation vacation(ManageSieveClient client, Lookup lookup) throws ManageSieveException {
    Optional<ExoSieveScript> exo = lookup.exo();
    String hash = lookup.exoHash();
    VacationSetting setting = exo.flatMap(ExoSieveScript::getVacation).map(SieveRuleEngine::toSetting).orElse(null);
    String foreign = lookup.foreign();
    if (foreign != null && policy.mayCarryVacation(client, lookup.scripts(), foreign)) {
      return new ServerVacation(VacationState.ELSEWHERE, setting, foreign, hash);
    }
    if (lookup.wrapperModified()) {
      // eXo's wrapper no longer reads as eXo's: named, so the interface says which script
      // to repair; "Re-publish" cannot rewrite it, the other script's name being lost.
      return new ServerVacation(VacationState.MODIFIED, setting, WRAPPER_NAME, hash);
    }
    if (lookup.exoText() == null) {
      return ServerVacation.none();
    }
    if (exo.isEmpty()) {
      // eXo's script no longer reads as eXo's: named, like a wrapper changed outside eXo,
      // so the interface says which script to repair and offers no "Re-publish", which
      // would have to drop the rules the script may hold.
      return new ServerVacation(VacationState.MODIFIED, setting, SCRIPT_NAME, hash);
    }
    if (setting == null) {
      return new ServerVacation(VacationState.NONE, null, null, hash);
    }
    if (setting.isEnabled() && !lookup.exoRuns()) {
      return new ServerVacation(VacationState.INACTIVE, setting, null, hash);
    }
    return new ServerVacation(VacationState.OWN, setting, null, hash);
  }

  /**
   * Refuses a reply this server cannot run: no {@code vacation}, or a window without
   * {@code date} and {@code relational}.
   *
   * @param client the client
   * @param vacation the reply
   * @throws ServerRuleUnsupportedException when it cannot
   */
  private void requireSupported(ManageSieveClient client, VacationSetting vacation) throws ServerRuleUnsupportedException {
    ServerRuleCapabilities capabilities = SieveCapabilityDerivation.derive(client.getCapabilities());
    boolean window = StringUtils.isNotBlank(vacation.getStart()) || StringUtils.isNotBlank(vacation.getEnd());
    if (!capabilities.isSupported(ServerRuleCapabilities.VACATION)
        || window && !capabilities.isSupported(ServerRuleCapabilities.VACATION_DATE_WINDOW)) {
      throw new ServerRuleUnsupportedException(ServerRuleUnsupportedException.VACATION_UNSUPPORTED);
    }
  }

  /**
   * The header model of a reply: the handle kept while the reply stays on, new when it is
   * switched on again, kept as it was when it is switched off.
   *
   * @param vacation the reply
   * @param days the interval
   * @param previous the reply eXo's script held, possibly null
   * @return the model
   * @throws IllegalArgumentException with a message code when a value is invalid
   */
  SieveVacation toVacation(VacationSetting vacation, int days, SieveVacation previous) {
    String handle;
    if (previous != null && (previous.enabled() || !vacation.isEnabled())) {
      handle = previous.handle();
    } else {
      handle = HANDLE_PREFIX + clock.millis();
    }
    return new SieveVacation(vacation.isEnabled(),
                        date(vacation.getStart()),
                        date(vacation.getEnd()),
                        StringUtils.trimToNull(vacation.getTimeZone()),
                        vacation.getSubject(),
                        vacation.getText(),
                        handle,
                        days);
  }

  /**
   * The form's value of a header model.
   *
   * @param vacation the model
   * @return the value, with LF line breaks
   */
  static VacationSetting toSetting(SieveVacation vacation) {
    return new VacationSetting(vacation.enabled(),
                               vacation.start() == null ? null : vacation.start().toString(),
                               vacation.end() == null ? null : vacation.end().toString(),
                               vacation.zone(),
                               vacation.subject(),
                               vacation.text().replace("\r\n", "\n"),
                               vacation.days(),
                               VacationSetting.Source.EXO);
  }

  /**
   * A calendar day.
   *
   * @param value {@code YYYY-MM-DD}, or blank
   * @return the day, or null
   * @throws IllegalArgumentException {@code emailConnector.absence.window.invalid} when
   *           not a day
   */
  private static LocalDate date(String value) {
    if (StringUtils.isBlank(value)) {
      return null;
    }
    try {
      return LocalDate.parse(value.trim());
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("emailConnector.absence.window.invalid", e);
    }
  }

  /**
   * An authenticated conversation as the session's caller.
   *
   * @param session the caller's own session
   * @return the client
   * @throws ServerRuleUnavailableException when it cannot be opened
   */
  private ManageSieveClient open(MailboxAclSession session) throws ServerRuleUnavailableException {
    try {
      return manageSieveConnector.open(session);
    } catch (ManageSieveException e) {
      throw unavailable(e);
    } catch (ConnectorCredentialsException | MailboxAclException e) {
      LOG.debug("No mail credentials for {} to reach the Sieve server: {}", session.username(), e.getMessage());
      throw new ServerRuleUnavailableException(ServerRuleUnavailableException.AUTHENTICATION, e);
    } catch (IllegalStateException e) {
      LOG.debug("No Sieve endpoint for connector {}: {}", session.connector().getId(), e.getMessage());
      throw new ServerRuleUnavailableException(ServerRuleUnavailableException.NOT_CONFIGURED, e);
    }
  }

  /**
   * The code a failed conversation is answered with; the server's text goes to the debug
   * log only.
   *
   * @param e the failure
   * @return the exception to throw
   */
  static ServerRuleUnavailableException unavailable(ManageSieveException e) {
    LOG.debug("Sieve server failed: {} {}", e.getKind(), e.getMessage());
    String code = switch (e.getKind()) {
    case AUTHENTICATION, NO_CREDENTIALS -> ServerRuleUnavailableException.AUTHENTICATION;
    case TLS_REQUIRED, UNSUPPORTED_MECHANISM -> ServerRuleUnavailableException.SERVER_UNSUPPORTED;
    case REFUSED -> ServerRuleUnavailableException.SERVER_REFUSED;
    default -> isHostNameMismatch(e) ? ServerRuleUnavailableException.TLS_HOST_NAME
                                     : ServerRuleUnavailableException.SERVER_UNREACHABLE;
    };
    return new ServerRuleUnavailableException(code, e);
  }

  /**
   * Whether a failure is the TLS host name check: the server's certificate does not name
   * the host eXo connected to, which the administrator fixes with
   * {@code email.connector.sieve.host}, and which a "server unreachable" would hide.
   *
   * @param failure the failure
   * @return true when a certificate exception in its causes says the name does not match
   */
  static boolean isHostNameMismatch(Throwable failure) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
      if (current instanceof CertificateException && current.getMessage() != null
          && (current.getMessage().contains("No subject alternative") || current.getMessage().contains("No name matching"))) {
        return true;
      }
    }
    return false;
  }
}
