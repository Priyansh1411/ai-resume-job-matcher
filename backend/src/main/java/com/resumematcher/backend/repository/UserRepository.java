package com.resumematcher.backend.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.resumematcher.backend.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, String> {

	Optional<User> findByEmail(String email);

	/**
	 * The user, with its row locked until the surrounding transaction ends
	 * ({@code SELECT ... FOR UPDATE}). Account deletion uses it so that two
	 * concurrent deletions of the same account are serialised: the second one
	 * waits, then finds no account.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select u from User u where u.id = :id")
	Optional<User> findByIdForUpdate(@Param("id") String id);

	/**
	 * The user, with its row share-locked until the surrounding transaction
	 * ends ({@code SELECT ... FOR SHARE}). A write on the account's behalf -
	 * an upload - holds it while it inserts, so it and the account's deletion
	 * (which takes the row {@code FOR UPDATE}) are serialised: whichever locks
	 * first finishes first, and the other then sees its result. Several
	 * uploads of one account don't block each other.
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select u from User u where u.id = :id")
	Optional<User> findByIdForShare(@Param("id") String id);

	/**
	 * Whether the account exists and has not expired at {@code now} (UTC, as
	 * stored): expired from its {@code expires_at} on. One primary-key lookup.
	 */
	@Query("select count(u) > 0 from User u where u.id = :id and (u.expiresAt is null or u.expiresAt > :now)")
	boolean existsActiveById(@Param("id") String id, @Param("now") LocalDateTime now);

	/** Ids of accounts expired at {@code now}, earliest first (idx_users_expires_at). */
	@Query("select u.id from User u where u.expiresAt <= :now order by u.expiresAt, u.id")
	List<String> findExpiredIds(@Param("now") LocalDateTime now, Limit limit);

	@Query("select count(u) from User u where u.expiresAt <= :now")
	long countExpired(@Param("now") LocalDateTime now);

}
