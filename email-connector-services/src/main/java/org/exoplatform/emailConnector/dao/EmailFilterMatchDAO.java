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
package org.exoplatform.emailConnector.dao;

import java.util.Collection;
import java.util.Date;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import org.exoplatform.emailConnector.entity.EmailFilterMatchEntity;

/**
 * The matches of eXo rules (changeset 1.0.0-exo-90654-05). Inserted through {@code saveAndFlush},
 * whose refusal by the unique key (USER_ID, FILTER_ID, MAIL_HEADER_HASH) is the
 * at-most-once decision; every read is scoped to the owner.
 */
public interface EmailFilterMatchDAO extends JpaRepository<EmailFilterMatchEntity, Long> {

  /**
   * One match of its owner.
   *
   * @param id the match's id
   * @param userId the owner
   * @return the match, or nothing when it is not this user's
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.id = :id AND fm.userId = :userId")
  List<EmailFilterMatchEntity> findByIdAndUserId(@Param("id")
  long id, @Param("userId")
  String userId);

  /**
   * The matches of one rule on some mails: which of them the rule already handled.
   *
   * @param userId the owner
   * @param filterId the rule
   * @param mailHeaderHashes the mails' Message-ID hashes, not empty
   * @return the matches found
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.filterId = :filterId"
      + " AND fm.mailHeaderHash IN :mailHeaderHashes")
  List<EmailFilterMatchEntity> findByFilterAndMails(@Param("userId")
  String userId, @Param("filterId")
  long filterId, @Param("mailHeaderHashes")
  Collection<String> mailHeaderHashes);

  /**
   * The matches on one mail, whatever rule: the mail's Automations panel.
   *
   * @param userId the owner
   * @param mailHeaderHash the mail's Message-ID hash
   * @return the matches, newest first
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.mailHeaderHash = :mailHeaderHash"
      + " ORDER BY fm.matchedDate DESC, fm.id DESC")
  List<EmailFilterMatchEntity> findByMail(@Param("userId")
  String userId, @Param("mailHeaderHash")
  String mailHeaderHash);

  /**
   * The matches on some mails, whatever rule: what a backend caller acting as the owner
   * reads for a batch of mails.
   *
   * @param userId the owner
   * @param mailHeaderHashes the mails' Message-ID hashes, not empty
   * @return the matches, newest first
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.mailHeaderHash IN :mailHeaderHashes"
      + " ORDER BY fm.matchedDate DESC, fm.id DESC")
  List<EmailFilterMatchEntity> findByMails(@Param("userId")
  String userId, @Param("mailHeaderHashes")
  Collection<String> mailHeaderHashes);

  /**
   * The log of one rule, newest first.
   *
   * @param userId the owner
   * @param filterId the rule
   * @param pageable the page, the log shows the newest hundred
   * @return the matches
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.filterId = :filterId"
      + " ORDER BY fm.matchedDate DESC, fm.id DESC")
  List<EmailFilterMatchEntity> findByFilter(@Param("userId")
  String userId, @Param("filterId")
  long filterId, Pageable pageable);

  /**
   * A user's matches waiting for the assistant, oldest first: the queue handler's read.
   *
   * @param userId the owner
   * @param agentStatus the status, {@code PENDING}
   * @param pageable how many
   * @return the matches
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.agentStatus = :agentStatus"
      + " ORDER BY fm.matchedDate ASC, fm.id ASC")
  List<EmailFilterMatchEntity> findByAgentStatus(@Param("userId")
  String userId, @Param("agentStatus")
  String agentStatus, Pageable pageable);

  /**
   * What the assistant's runs on a user's latest matches did, newest match first: the
   * read that finds the reply drafts they prepared (EXO-98147). The outputs alone, never
   * searched: Oracle compares no CLOB.
   *
   * @param userId the owner
   * @param agentStatus the status, {@code DONE}
   * @param pageable how many
   * @return the outputs, as JSON
   */
  @Query("SELECT fm.agentOutput FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.agentStatus = :agentStatus"
      + " AND fm.agentOutput IS NOT NULL ORDER BY fm.matchedDate DESC, fm.id DESC")
  List<String> findLatestAgentOutputs(@Param("userId")
  String userId, @Param("agentStatus")
  String agentStatus, Pageable pageable);

  /**
   * Every user's matches in some assistant statuses, by id, after a given one: the
   * startup sweep's read, which pages by id so that a match it could not release is not
   * read again.
   *
   * @param statuses the statuses, {@code PENDING} and {@code RUNNING}
   * @param afterId the last id read, 0 for the first page
   * @param pageable how many
   * @return the matches, by ascending id
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.agentStatus IN :statuses AND fm.id > :afterId ORDER BY fm.id ASC")
  List<EmailFilterMatchEntity> findByAgentStatuses(@Param("statuses")
  Collection<String> statuses, @Param("afterId")
  long afterId, Pageable pageable);

  /**
   * Moves one match from an assistant status to another, only if it is still in the
   * first: the claim that makes one node, and one only, act on it.
   *
   * @param id the match
   * @param from the status it must be in
   * @param to the status it is moved to
   * @return 1 when moved, 0 when it was no longer in {@code from}
   */
  @Transactional
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("UPDATE EmailFilterMatchEntity fm SET fm.agentStatus = :to WHERE fm.id = :id AND fm.agentStatus = :from")
  int updateAgentStatusIf(@Param("id")
  long id, @Param("from")
  String from, @Param("to")
  String to);

  /**
   * A user's matches the assistant's handler takes up, oldest first: those waiting, and
   * those left running by a run that cannot be alive any more -- one whose last write is
   * older than the queue's run ceiling.
   *
   * @param userId the owner
   * @param pending the waiting status, {@code PENDING}
   * @param running the running status, {@code RUNNING}
   * @param runningBefore a running match whose last write is older than this is taken up
   * @param pageable how many
   * @return the matches
   */
  @Query("SELECT fm FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND (fm.agentStatus = :pending"
      + " OR (fm.agentStatus = :running AND (fm.agentDate IS NULL OR fm.agentDate < :runningBefore)))"
      + " ORDER BY fm.matchedDate ASC, fm.id ASC")
  List<EmailFilterMatchEntity> findDueForAgent(@Param("userId")
  String userId, @Param("pending")
  String pending, @Param("running")
  String running, @Param("runningBefore")
  Date runningBefore, Pageable pageable);

  /**
   * How many of a user's matches are in an assistant status: the pending cap.
   *
   * @param userId the owner
   * @param agentStatus the status
   * @return the count
   */
  @Query("SELECT COUNT(fm) FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.agentStatus = :agentStatus")
  long countByAgentStatus(@Param("userId")
  String userId, @Param("agentStatus")
  String agentStatus);

  /**
   * How many of a user's matches the assistant ran on since a date -- each match once,
   * however many times it was run: the daily cap.
   * A match counts once its run started -- it holds the run's conversation -- and its
   * last write of the assistant is that recent; a match skipped, or still waiting for
   * its first run, holds no conversation or is not in the given statuses.
   *
   * @param userId the owner
   * @param statuses the statuses of a match whose assistant was called: running, given
   *          back for another attempt, done, failed
   * @param since the start of the day
   * @return the count
   */
  @Query("SELECT COUNT(fm) FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.agentStatus IN :statuses"
      + " AND fm.agentConversationId IS NOT NULL AND fm.agentDate >= :since")
  long countAgentRunsSince(@Param("userId")
  String userId, @Param("statuses")
  Collection<String> statuses, @Param("since")
  Date since);

  /**
   * Deletes a user's matches older than a date: the log's retention.
   *
   * @param userId the owner
   * @param before the oldest date kept
   * @return how many were deleted
   */
  @Transactional
  @Modifying
  @Query("DELETE FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.matchedDate < :before")
  int deleteOlderThan(@Param("userId")
  String userId, @Param("before")
  Date before);

  /**
   * The rule and the Message-ID of some of a user's matches.
   *
   * @param userId the owner
   * @param ids the matches
   * @return rows of match id, rule id and Message-ID
   */
  @Query("SELECT fm.id, fm.filterId, fm.mailHeaderId FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.id IN :ids")
  List<Object[]> findMatchKeys(@Param("userId")
  String userId, @Param("ids")
  Collection<Long> ids);

  /**
   * The ids of a user's matches older than a date: those the log's retention deletes.
   *
   * @param userId the owner
   * @param before the oldest date kept
   * @return the ids
   */
  @Query("SELECT fm.id FROM EmailFilterMatchEntity fm WHERE fm.userId = :userId AND fm.matchedDate < :before")
  List<Long> findIdsOlderThan(@Param("userId")
  String userId, @Param("before")
  Date before);
}
