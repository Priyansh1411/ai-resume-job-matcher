package com.resumematcher.backend.repository;

import java.util.Optional;

import com.resumematcher.backend.entity.User;
import jakarta.persistence.LockModeType;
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

}
