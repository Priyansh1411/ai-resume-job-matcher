package com.resumematcher.backend.ai;

import java.nio.charset.StandardCharsets;
import java.util.Collection;

/**
 * Conservative upper bounds on how many tokens a provider will count for a
 * request, without bundling a tokenizer.
 *
 * <p>The bound relies on one property of the byte-level BPE tokenizers used by
 * the configured OpenAI models (cl100k / o200k families): every token encodes
 * at least one byte of UTF-8, so a text never has more tokens than UTF-8
 * bytes. For English the real count is typically about a quarter of this, so
 * the bound over-reserves; that is deliberate - it is used for input limits
 * and for budget reservation, where under-counting is the failure to avoid.
 * Message framing (role markers, separators, reply priming) is covered by a
 * fixed per-message and per-request allowance that is larger than the few
 * tokens the provider documents.
 */
public final class TokenEstimates {

	/** Allowance for each chat message's framing tokens. */
	public static final long PER_MESSAGE_OVERHEAD = 16;

	/** Allowance for request-level framing (reply priming, response format). */
	public static final long PER_REQUEST_OVERHEAD = 16;

	private TokenEstimates() {
	}

	/** Upper bound on the tokens of one text: its UTF-8 byte length. */
	public static long upperBound(String text) {
		return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
	}

	/**
	 * Upper bound for a chat request: every message's content, plus anything
	 * else serialised into the prompt (e.g. a JSON schema), plus framing.
	 */
	public static long chatInputUpperBound(Collection<String> messageContents, String additionalPromptMaterial) {
		long total = PER_REQUEST_OVERHEAD + upperBound(additionalPromptMaterial);
		for (String content : messageContents) {
			total += PER_MESSAGE_OVERHEAD + upperBound(content);
		}
		return total;
	}

	/** Upper bound for an embeddings request: the sum over its inputs. */
	public static long embeddingInputUpperBound(Collection<String> inputs) {
		long total = 0;
		for (String input : inputs) {
			total += upperBound(input);
		}
		return total;
	}

}
