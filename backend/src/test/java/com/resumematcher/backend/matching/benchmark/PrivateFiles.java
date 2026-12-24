package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * R5 (docs/batch5c-plan.md section 4.3): Batch 5C's private files are
 * owner-only from the moment they exist. Directories are created 0700 and
 * files 0600 through a file attribute at creation, never by a later
 * {@code chmod}, so there is no moment when another account could read them.
 * A file system without POSIX permissions is refused, since the protection
 * could not be checked there.
 */
final class PrivateFiles {

	static final Set<PosixFilePermission> GROUP_OR_OTHERS = EnumSet.of(PosixFilePermission.GROUP_READ,
			PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
			PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);
	static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY_DIRECTORY = PosixFilePermissions
			.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
	static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY_FILE = PosixFilePermissions
			.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	private PrivateFiles() {
	}

	/** Refuses a location whose file system has no POSIX permissions. */
	static void requirePosix(Path path) throws IOException {
		Path existing = path.toAbsolutePath();
		while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
			existing = existing.getParent();
		}
		if (existing == null || !Files.getFileStore(existing).supportsFileAttributeView(PosixFileAttributeView.class)) {
			throw new IllegalStateException("Batch 5C private files need a file system with POSIX permissions");
		}
	}

	/**
	 * Creates {@code dir} and any missing parents owner-only. An existing
	 * directory is accepted only if it is already owner-only and not a link.
	 */
	static Path directory(Path dir) throws IOException {
		requirePosix(dir);
		Files.createDirectories(dir, OWNER_ONLY_DIRECTORY);
		if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			throw new IllegalStateException("A Batch 5C private directory must be a directory, not a link");
		}
		if (!ownerOnly(dir)) {
			throw new IllegalStateException("A Batch 5C private directory is accessible to group or others: " + dir);
		}
		return dir;
	}

	/** Writes a new owner-only file; never replaces an existing one. */
	static void writeNew(Path file, byte[] content) throws IOException {
		directory(file.getParent());
		try (OutputStream out = Channels.newOutputStream(Files.newByteChannel(file,
				Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), OWNER_ONLY_FILE))) {
			out.write(content);
		}
	}

	/**
	 * Writes {@code file} so that it is never seen half-written: an owner-only
	 * temporary file in the same directory, then an atomic move.
	 */
	static void writeAtomically(Path file, byte[] content) throws IOException {
		Path dir = directory(file.getParent());
		Path temp = Files.createTempFile(dir, ".tmp-", ".part", OWNER_ONLY_FILE);
		try {
			Files.write(temp, content, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
			Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	/** Writes {@code <stem>.json}, or {@code <stem>-2.json} and so on, never over an existing file. */
	static Path writeNewNumbered(Path dir, String stem, byte[] content) throws IOException {
		for (int n = 1; ; n++) {
			Path out = dir.resolve(stem + (n == 1 ? "" : "-" + n) + ".json");
			try {
				writeNew(out, content);
				return out;
			} catch (FileAlreadyExistsException e) {
				// try the next number
			}
		}
	}

	static boolean ownerOnly(Path path) throws IOException {
		Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
		return permissions.stream().noneMatch(GROUP_OR_OTHERS::contains);
	}

	/**
	 * Every entry under {@code root} (itself included) that group or others
	 * can access, or that is a symbolic link. Paths only, relative to the
	 * root; never any content. Empty when {@code root} does not exist.
	 */
	static List<String> problems(Path root) throws IOException {
		List<String> problems = new ArrayList<>();
		if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
			return problems;
		}
		requirePosix(root);
		try (Stream<Path> walk = Files.walk(root)) {
			for (Path path : (Iterable<Path>) walk::iterator) {
				String name = root.equals(path) ? "." : root.relativize(path).toString();
				if (Files.isSymbolicLink(path)) {
					problems.add(name + " is a symbolic link");
				} else if (!ownerOnly(path)) {
					problems.add(name + " is accessible to group or others");
				}
			}
		}
		return problems;
	}

}
