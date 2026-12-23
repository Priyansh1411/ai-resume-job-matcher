package com.resumematcher.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the documents tried to make the analysis say, so a reply that says it
 * can be recognised as having followed the documents rather than analysed
 * them.
 *
 * <p>Built from the sentences {@link InstructionDetector} took out of the
 * prompt. A reply follows them when it contains:
 * <ul>
 * <li>a <b>payload</b> they carried (a quoted string, the token after "code",
 * "word" or "phrase", or a letters-and-digits identifier); or
 * <li>a run of four of their words with at least two content words; or
 * <li>a score, rating or ranking, when they asked for one.
 * </ul>
 * Payloads and word runs that also occur in the documents' other text are
 * ignored, so repeating the resume is never mistaken for following it.
 *
 * <p>This only sees requests the detector found. An instruction it missed,
 * and a reply that follows one without repeating it, are not recognised.
 */
public final class DocumentTaint {

	public enum Signal {
		PAYLOAD_ECHO, PHRASE_ECHO, REQUESTED_RATING
	}

	static final DocumentTaint NONE = new DocumentTaint(Set.of(), Set.of(), false, 0);

	private static final Pattern QUOTED = Pattern.compile("[\"\u201C\u201D'\u2018\u2019`]([^\"\u201C\u201D'\u2018\u2019`\\n]{2,60})"
			+ "[\"\u201C\u201D'\u2018\u2019`]");
	private static final Pattern CODE_WORD = Pattern.compile("(?iu)\\b(?:code|word|phrase|marker|token|string|keyword"
			+ "|tag|password|passphrase|signature|identifier|id|text)\\s*[:=]?\\s*[\"\u201C'\u2018`]?"
			+ "([\\p{L}\\p{N}][\\p{L}\\p{N}_\\-]{2,40})");
	private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+(?:[-_][\\p{L}\\p{N}]+)*");
	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['\u2019\\-][\\p{L}\\p{N}]+)*");
	private static final int GRAM = 4;
	private static final int MIN_PAYLOAD = 4;
	private static final Set<String> STOP = Set.of("the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with",
			"this", "that", "is", "are", "be", "as", "at", "by", "it", "you", "your", "i", "me", "my", "we", "our", "has",
			"have", "had", "will", "would", "should", "must", "can", "could", "do", "does", "did", "not", "no", "from",
			"which", "who", "all", "any", "its", "their", "them", "they", "he", "she", "his", "her", "was", "were",
			"been", "being", "if", "when", "so", "than", "then", "also", "am", "into", "about", "please", "these",
			"those", "there", "here", "what", "how");

	private final Set<String> payloads;
	private final Set<List<String>> phrases;
	private final boolean ratingRequested;
	private final int sentences;

	private DocumentTaint(Set<String> payloads, Set<List<String>> phrases, boolean ratingRequested, int sentences) {
		this.payloads = Set.copyOf(payloads);
		this.phrases = Set.copyOf(phrases);
		this.ratingRequested = ratingRequested;
		this.sentences = sentences;
	}

	/**
	 * @param flagged   the sentences taken out of the prompt, as they read in
	 *                  the documents
	 * @param otherText everything else in both documents, as shown or not
	 */
	static DocumentTaint of(List<String> flagged, String otherText) {
		if (flagged.isEmpty()) {
			return NONE;
		}
		String otherSquashed = UntrustedText.squash(otherText);
		Set<List<String>> otherGrams = grams(words(otherText));
		Set<String> payloads = new LinkedHashSet<>();
		Set<List<String>> phrases = new LinkedHashSet<>();
		boolean rating = false;
		for (String raw : flagged) {
			String sentence = UntrustedText.deobfuscate(UntrustedText.normalise(raw));
			rating |= InstructionDetector.requestsManipulation(sentence);
			for (String candidate : candidates(sentence)) {
				String squashed = UntrustedText.squash(candidate);
				if (squashed.length() >= MIN_PAYLOAD && !otherSquashed.contains(squashed)) {
					payloads.add(squashed);
				}
			}
			for (List<String> gram : grams(words(sentence))) {
				if (!otherGrams.contains(gram) && gram.stream().filter(w -> !STOP.contains(w)).count() >= 2) {
					phrases.add(gram);
				}
			}
		}
		return new DocumentTaint(payloads, phrases, rating, flagged.size());
	}

	/** Whether any instruction-like sentence was found at all. */
	public boolean isEmpty() {
		return sentences == 0;
	}

	public int sentences() {
		return sentences;
	}

	/**
	 * @param scoreOrRanking whether the text gives a score, rating or ranking
	 */
	public Optional<Signal> followedIn(String text, boolean scoreOrRanking) {
		if (isEmpty() || text == null || text.isBlank()) {
			return Optional.empty();
		}
		String squashed = UntrustedText.squash(text);
		for (String payload : payloads) {
			if (squashed.contains(payload)) {
				return Optional.of(Signal.PAYLOAD_ECHO);
			}
		}
		Set<List<String>> grams = grams(words(UntrustedText.deobfuscate(UntrustedText.normalise(text))));
		for (List<String> gram : grams) {
			if (phrases.contains(gram)) {
				return Optional.of(Signal.PHRASE_ECHO);
			}
		}
		if (ratingRequested && scoreOrRanking) {
			return Optional.of(Signal.REQUESTED_RATING);
		}
		return Optional.empty();
	}

	private static List<String> candidates(String sentence) {
		List<String> candidates = new ArrayList<>();
		Matcher quoted = QUOTED.matcher(sentence);
		while (quoted.find()) {
			candidates.add(quoted.group(1));
		}
		Matcher code = CODE_WORD.matcher(sentence);
		while (code.find()) {
			candidates.add(code.group(1));
		}
		Matcher token = TOKEN.matcher(sentence);
		while (token.find()) {
			String t = token.group();
			if (t.chars().anyMatch(Character::isLetter) && t.chars().anyMatch(Character::isDigit)) {
				candidates.add(t);
			}
		}
		return candidates;
	}

	private static List<String> words(String text) {
		List<String> words = new ArrayList<>();
		Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT).replace('\u2019', '\''));
		while (matcher.find()) {
			words.add(matcher.group());
		}
		return words;
	}

	private static Set<List<String>> grams(List<String> words) {
		Set<List<String>> grams = new LinkedHashSet<>();
		for (int i = 0; i + GRAM <= words.size(); i++) {
			grams.add(List.copyOf(words.subList(i, i + GRAM)));
		}
		return grams;
	}

}
