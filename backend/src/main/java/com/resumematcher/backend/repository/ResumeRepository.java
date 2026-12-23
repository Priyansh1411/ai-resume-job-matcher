package com.resumematcher.backend.repository;

import java.util.Optional;

import com.resumematcher.backend.entity.Resume;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ResumeRepository extends JpaRepository<Resume, String> {

	/**
	 * The resume, only if it belongs to {@code ownerId}. Ownership is part of
	 * the query itself, so another user's resume is indistinguishable from one
	 * that doesn't exist - same result, same single query - and callers can't
	 * forget the ownership check.
	 */
	Optional<Resume> findByIdAndOwnerId(String id, String ownerId);

}
