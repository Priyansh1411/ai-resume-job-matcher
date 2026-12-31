package com.resumematcher.backend.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.resumematcher.backend.entity.Resume;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ResumeRepository extends JpaRepository<Resume, String> {

	/**
	 * The resume, only if it belongs to {@code ownerId}. Ownership is part of
	 * the query itself, so another user's resume is indistinguishable from one
	 * that doesn't exist - same result, same single query - and callers can't
	 * forget the ownership check.
	 */
	Optional<Resume> findByIdAndOwnerId(String id, String ownerId);

	/**
	 * {@code ownerId}'s resumes, newest first, as summaries: the extracted text
	 * is never selected. Ties on created_at (same microsecond) fall back to id
	 * so the order is stable between calls.
	 */
	@Query("select new com.resumematcher.backend.repository.ResumeSummary("
			+ "r.id, r.originalFilename, r.contentType, r.fileSizeBytes, r.processingStatus, r.createdAt) "
			+ "from Resume r where r.ownerId = :ownerId order by r.createdAt desc, r.id desc")
	List<ResumeSummary> findSummariesByOwnerId(@Param("ownerId") String ownerId, Limit limit);

	long countByOwnerId(String ownerId);

	/**
	 * Deletes the resume only if it belongs to {@code ownerId}, in one
	 * statement - so there's no window between an ownership check and the
	 * delete - and returns how many rows went (0 or 1). Its profile and skills
	 * go with it in the same statement: resume_profiles and resume_skills
	 * reference resumes ON DELETE CASCADE (V2, V3 migrations).
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Resume r where r.id = :id and r.ownerId = :ownerId")
	int deleteByIdAndOwnerId(@Param("id") String id, @Param("ownerId") String ownerId);

	/**
	 * Deletes every resume belonging to {@code ownerId}, in one statement, and
	 * returns how many went. Their profiles and skills go with them through the
	 * same ON DELETE CASCADE foreign keys as above. Used by account deletion.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Resume r where r.ownerId = :ownerId")
	int deleteAllByOwnerId(@Param("ownerId") String ownerId);

	/** How many resumes belong to accounts expired at {@code now}. */
	@Query("select count(r) from Resume r where r.ownerId in "
			+ "(select u.id from User u where u.expiresAt <= :now)")
	long countOwnedByExpiredAccounts(@Param("now") LocalDateTime now);

	/** Resumes without an owner (see docs/privacy.md, "Resumes without an owner"). */
	long countByOwnerIdIsNull();

	/**
	 * Deletes at most {@code limit} resumes without an owner, with their
	 * profiles and skills (ON DELETE CASCADE), and returns how many went.
	 * Only the retention job calls it, and only when explicitly configured to.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = "DELETE FROM resumes WHERE owner_id IS NULL LIMIT :limit", nativeQuery = true)
	int deleteOwnerless(@Param("limit") int limit);

}
