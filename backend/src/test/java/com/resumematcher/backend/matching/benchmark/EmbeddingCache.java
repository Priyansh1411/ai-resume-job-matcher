package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Embeddings on disk, keyed by model, dimensions, preprocessing version and
 * input text, so a repeated live run spends nothing on texts it has already
 * embedded. Stores vectors only, never the text. An entry that is not a
 * complete, finite, non-zero vector of the expected dimension is ignored.
 */
final class EmbeddingCache {

	private final Path dir;
	private final String model;
	private final int dimensions;
	private final String preprocessing;
	private final ObjectMapper mapper = new ObjectMapper();

	EmbeddingCache(Path dir, String model, int dimensions, String preprocessing) {
		this.dir = dir;
		this.model = model;
		this.dimensions = dimensions;
		this.preprocessing = preprocessing;
	}

	Optional<float[]> get(String text) {
		Path file = file(text);
		if (!Files.isRegularFile(file)) {
			return Optional.empty();
		}
		try {
			JsonNode node = mapper.readTree(file.toFile());
			if (!model.equals(node.path("model").asText()) || node.path("dimensions").asInt() != dimensions
					|| !preprocessing.equals(node.path("preprocessing").asText())) {
				return Optional.empty();
			}
			JsonNode vector = node.path("vector");
			if (vector.size() != dimensions) {
				return Optional.empty();
			}
			// The same checks the client applies to a provider reply, so a damaged
			// or hand-edited entry is a miss (and re-embedded), never a bad score.
			float[] values = new float[vector.size()];
			double squaredNorm = 0;
			for (int i = 0; i < values.length; i++) {
				JsonNode component = vector.get(i);
				values[i] = (float) component.asDouble();
				if (!component.isNumber() || !Float.isFinite(values[i])) {
					return Optional.empty();
				}
				squaredNorm += (double) values[i] * values[i];
			}
			return squaredNorm == 0 ? Optional.empty() : Optional.of(values);
		} catch (IOException e) {
			return Optional.empty();
		}
	}

	void put(String text, float[] vector) {
		ObjectNode node = mapper.createObjectNode();
		node.put("model", model);
		node.put("dimensions", dimensions);
		node.put("preprocessing", preprocessing);
		ArrayNode values = node.putArray("vector");
		for (float value : vector) {
			values.add(value);
		}
		try {
			Files.createDirectories(dir);
			Path file = file(text);
			Path temporary = Files.createTempFile(dir, "embedding", ".tmp");
			mapper.writeValue(temporary.toFile(), node);
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			throw new IllegalStateException("Could not write the embedding cache", e);
		}
	}

	private Path file(String text) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (String part : new String[] {model, String.valueOf(dimensions), preprocessing, text}) {
				digest.update(part.getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
			}
			return dir.resolve(HexFormat.of().formatHex(digest.digest()) + ".json");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
