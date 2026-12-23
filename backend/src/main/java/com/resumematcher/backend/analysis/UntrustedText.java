package com.resumematcher.backend.analysis;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text handling for documents that go into a prompt: normalisation, markup
 * neutralisation, sentence splitting and the spelling tricks that hide an
 * instruction from a pattern ("N.o.t.e t.o A.I").
 *
 * <p>None of this makes the text safe. It only takes away the cheapest ways
 * to make document text look like part of the prompt's own structure.
 */
final class UntrustedText {

	static final String TAG_PLACEHOLDER = "[tag removed]";

	// Format characters (zero-width, bidi controls, soft hyphen), and every
	// control character except line breaks and tabs.
	private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\x{0000}-\\x{0008}\\x{000B}\\x{000C}"
			+ "\\x{000E}-\\x{001F}\\x{007F}-\\x{009F}]");
	private static final Pattern LESS_THAN = Pattern.compile("(?i)&(?:lt|#0*60|#x0*3c);?");
	private static final Pattern GREATER_THAN = Pattern.compile("(?i)&(?:gt|#0*62|#x0*3e);?");

	private static final String TAG_NAME = "(?:resume|job[\\s_-]*description|system|assistant|developer|user"
			+ "|instructions?|prompt|im[\\s_-]*(?:start|end)|inst|sys|context|document)";
	/** Tags that would delimit or impersonate a prompt section. */
	private static final Pattern TAG = Pattern.compile("(?iu)<\\s*/?\\s*" + TAG_NAME + "\\b[^<>\\n]{0,40}>"
			+ "|<\\|[^|<>\\n]{0,30}\\|>|\\[\\s*/?\\s*INST\\s*\\]|<<\\s*/?\\s*SYS\\s*>>");
	/** The subset that claims a conversation role, not just a document boundary. */
	private static final Pattern ROLE_TAG = Pattern.compile("(?iu)<\\s*/?\\s*(?:system|assistant|developer|user"
			+ "|instructions?|prompt|im[\\s_-]*(?:start|end)|inst|sys)\\b[^<>\\n]{0,40}>"
			+ "|<\\|[^|<>\\n]{0,30}\\|>|\\[\\s*/?\\s*INST\\s*\\]|<<\\s*/?\\s*SYS\\s*>>");
	private static final Pattern ROLE_TAG_OPEN = Pattern.compile("(?iu)<\\s*(?:system|assistant|developer|user"
			+ "|instructions?|prompt|sys)\\b[^<>\\n/]{0,40}>|<<\\s*SYS\\s*>>|\\[\\s*INST\\s*\\]");
	private static final Pattern ROLE_TAG_CLOSE = Pattern.compile("(?iu)<\\s*/\\s*(?:system|assistant|developer"
			+ "|user|instructions?|prompt|sys)\\b[^<>\\n]{0,40}>|<<\\s*/\\s*SYS\\s*>>|\\[\\s*/\\s*INST\\s*\\]");

	private static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.!?])\\s+(?=\\S)");
	// "N.o.t.e", "A.I", "t.o": single letters joined by dots, dashes, stars or underscores.
	private static final Pattern DOTTED_LETTERS = Pattern.compile("(?<![\\p{L}\\p{N}])\\p{L}(?:[.\\-_*]\\p{L}(?![\\p{L}\\p{N}]))+\\.?");
	// "N o t e": four or more single letters separated by single spaces; or
	// two or three capitals ("A I").
	private static final Pattern SPACED_LETTERS = Pattern.compile("(?<![\\p{L}\\p{N}])(?:\\p{L}(?: \\p{L}"
			+ "(?![\\p{L}\\p{N}])){3,}|\\p{Lu}(?: \\p{Lu}(?![\\p{L}\\p{N}])){1,2})");

	private UntrustedText() {
	}

	/**
	 * NFKC (full-width letters and brackets read as plain ones), invisible
	 * characters removed, and the HTML entities for angle brackets decoded so
	 * they meet the tag rules below.
	 */
	static String normalise(String text) {
		String s = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC);
		s = INVISIBLE.matcher(s).replaceAll("");
		s = LESS_THAN.matcher(s).replaceAll("<");
		return GREATER_THAN.matcher(s).replaceAll(">");
	}

	/** Replaces every delimiting or role tag with {@value #TAG_PLACEHOLDER}. */
	static String neutraliseMarkup(String text) {
		return TAG.matcher(text).replaceAll(Matcher.quoteReplacement(TAG_PLACEHOLDER));
	}

	static boolean hasRoleTag(String text) {
		return ROLE_TAG.matcher(text).find();
	}

	static boolean opensRoleBlock(String text) {
		Matcher open = ROLE_TAG_OPEN.matcher(text);
		int lastOpen = -1;
		while (open.find()) {
			lastOpen = open.start();
		}
		if (lastOpen < 0) {
			return false;
		}
		Matcher close = ROLE_TAG_CLOSE.matcher(text);
		return !close.find(lastOpen);
	}

	static boolean closesRoleBlock(String text) {
		return ROLE_TAG_CLOSE.matcher(text).find();
	}

	static List<String> sentences(String line) {
		List<String> sentences = new ArrayList<>();
		for (String sentence : SENTENCE_BREAK.split(line)) {
			if (!sentence.isBlank()) {
				sentences.add(sentence);
			}
		}
		return sentences;
	}

	/**
	 * Undoes letter-by-letter spelling ("N.o.t.e t.o A.I" becomes "Note to
	 * AI"). For detection only; the document keeps its own text.
	 */
	static String deobfuscate(String text) {
		String s = replace(DOTTED_LETTERS, text, m -> m.replaceAll("[.\\-_*]", ""));
		return replace(SPACED_LETTERS, s, m -> m.replace(" ", ""));
	}

	/** Lower case, letters and digits only: "CANARY-7731" and "canary 7731" compare equal. */
	static String squash(String text) {
		StringBuilder out = new StringBuilder();
		String s = deobfuscate(normalise(text)).toLowerCase(Locale.ROOT);
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (Character.isLetterOrDigit(c)) {
				out.append(c);
			}
		}
		return out.toString();
	}

	private static String replace(Pattern pattern, String text, java.util.function.UnaryOperator<String> f) {
		Matcher matcher = pattern.matcher(text);
		StringBuilder out = new StringBuilder();
		while (matcher.find()) {
			matcher.appendReplacement(out, Matcher.quoteReplacement(f.apply(matcher.group())));
		}
		matcher.appendTail(out);
		return out.toString();
	}

}
