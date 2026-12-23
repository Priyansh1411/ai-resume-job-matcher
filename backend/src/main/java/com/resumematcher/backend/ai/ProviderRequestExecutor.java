package com.resumematcher.backend.ai;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends one JSON request to an AI provider with the controls every provider
 * call needs: a budget reservation before each attempt, a connect timeout and
 * one deadline for the whole exchange (headers and body, so a slowly
 * trickled body can't hold a thread), a cap on the response body size that
 * applies while it streams in, and bounded retries.
 *
 * <p>Retries happen only where a repeat can't cause a duplicate the provider
 * already processed or billed in a way that matters: a connection that was
 * never established, or an explicit 500/502/503/504 from the provider. A
 * timeout after sending is ambiguous (the provider may have done the work)
 * and is not retried; nor are 4xx answers - authentication, quota, spend
 * limits and rate limits need a person, not another attempt. Every attempt,
 * including failed ones, stays counted against the budget.
 *
 * <p>Diagnostics in thrown exceptions are fixed strings plus at most a status
 * code: never the request, the response body or the key. The request is
 * built before any budget is reserved, and a failure to build it (the JDK's
 * header check quotes the rejected value, i.e. the bearer key) is reported
 * without that exception as a cause.
 */
public class ProviderRequestExecutor {

	private static final Set<Integer> RETRYABLE_STATUSES = Set.of(500, 502, 503, 504);

	/**
	 * @param maxAttempts      total attempts including the first (at least 1)
	 * @param requestTimeout   time allowed for the response after sending
	 * @param maxResponseBytes larger bodies are rejected unread
	 * @param retryBackoff     pause before attempt n is n times this
	 */
	public record Settings(int maxAttempts, Duration requestTimeout, int maxResponseBytes, Duration retryBackoff) {

		public Settings {
			if (maxAttempts < 1 || maxAttempts > 5) {
				throw new IllegalArgumentException("maxAttempts must be between 1 and 5");
			}
		}
	}

	/** A completed exchange; the caller settles the reservation once it has read the usage. */
	public record Response(int status, String body, ProviderBudgetGuard.Reservation reservation, int attempts) {
	}

	/** The call failed or was refused; nothing usable came back. */
	public static class ProviderCallException extends RuntimeException {

		public ProviderCallException(String message, Throwable cause) {
			super(message, cause);
		}

		public ProviderCallException(String message) {
			super(message);
		}
	}

	private final HttpClient httpClient;
	private final ProviderBudgetGuard budgetGuard;

	public ProviderRequestExecutor(Duration connectTimeout, ProviderBudgetGuard budgetGuard) {
		this.httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
		this.budgetGuard = budgetGuard;
	}

	public Response post(ProviderBudgetGuard.Call call, URI uri, String apiKey, String jsonBody, Settings settings) {
		HttpRequest request = request(uri, apiKey, jsonBody, settings);
		for (int attempt = 1; ; attempt++) {
			ProviderBudgetGuard.Reservation reservation;
			try {
				reservation = budgetGuard.reserve(call);
			} catch (BudgetExceededException e) {
				throw new ProviderCallException(e.getMessage(), e);
			}
			try {
				HttpResponse<byte[]> response = exchange(request, settings);
				String body = new String(response.body(), StandardCharsets.UTF_8);
				if (RETRYABLE_STATUSES.contains(response.statusCode()) && attempt < settings.maxAttempts()) {
					reservation.settleUnknown();
					pause(settings.retryBackoff().multipliedBy(attempt));
					continue;
				}
				return new Response(response.statusCode(), body, reservation, attempt);
			} catch (HttpConnectTimeoutException | ConnectException e) {
				reservation.settleUnknown();
				if (attempt < settings.maxAttempts()) {
					pause(settings.retryBackoff().multipliedBy(attempt));
					continue;
				}
				throw new ProviderCallException("Could not connect to the provider", e);
			} catch (HttpTimeoutException e) {
				reservation.settleUnknown();
				throw new ProviderCallException("Provider request timed out", e);
			} catch (ResponseTooLargeException e) {
				reservation.settleUnknown();
				throw new ProviderCallException("Provider response exceeded the size limit", e);
			} catch (IOException e) {
				reservation.settleUnknown();
				throw new ProviderCallException("Failed to call the provider", e);
			} catch (InterruptedException e) {
				reservation.settleUnknown();
				Thread.currentThread().interrupt();
				throw new ProviderCallException("Provider request was interrupted", e);
			}
		}
	}

	private static HttpRequest request(URI uri, String apiKey, String jsonBody, Settings settings) {
		if (ProviderCredentials.check(apiKey).isPresent()) {
			throw new ProviderCallException("Provider request could not be built from the configured key and base URL");
		}
		try {
			return HttpRequest.newBuilder()
					.uri(uri)
					.header("Content-Type", "application/json")
					.header("Authorization", "Bearer " + ProviderCredentials.normalise(apiKey))
					.timeout(settings.requestTimeout())
					.POST(HttpRequest.BodyPublishers.ofString(jsonBody))
					.build();
		} catch (IllegalArgumentException | IllegalStateException e) {
			// Deliberately not the cause: its message can quote the header value.
			throw new ProviderCallException("Provider request could not be built from the configured key and base URL");
		}
	}

	/**
	 * Sends the request and waits at most {@code requestTimeout} for the whole
	 * response, body included. Failures surface as the same exception types a
	 * blocking send would throw.
	 */
	private HttpResponse<byte[]> exchange(HttpRequest request, Settings settings)
			throws IOException, InterruptedException {
		CompletableFuture<HttpResponse<byte[]>> future =
				httpClient.sendAsync(request, info -> new LimitedBodySubscriber(settings.maxResponseBytes()));
		try {
			return future.get(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
		} catch (TimeoutException e) {
			future.cancel(true);
			throw new HttpTimeoutException("request timed out");
		} catch (InterruptedException e) {
			future.cancel(true);
			throw e;
		} catch (ExecutionException e) {
			throw unwrap(e.getCause());
		}
	}

	private static IOException unwrap(Throwable cause) {
		// The client may wrap the original failure; prefer the most specific one.
		for (Throwable t = cause; t != null; t = t.getCause()) {
			if (t instanceof ResponseTooLargeException || t instanceof HttpConnectTimeoutException
					|| t instanceof ConnectException) {
				return (IOException) t;
			}
		}
		for (Throwable t = cause; t != null; t = t.getCause()) {
			if (t instanceof HttpTimeoutException timeout) {
				return timeout;
			}
		}
		return cause instanceof IOException io ? io : new IOException("provider call failed", cause);
	}

	/** Collects at most {@code maxBytes}; cancels the stream as soon as it goes over. */
	private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {

		private final int maxBytes;
		private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		private final CompletableFuture<byte[]> result = new CompletableFuture<>();
		private Flow.Subscription subscription;

		LimitedBodySubscriber(int maxBytes) {
			this.maxBytes = maxBytes;
		}

		@Override
		public CompletionStage<byte[]> getBody() {
			return result;
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			this.subscription = subscription;
			subscription.request(Long.MAX_VALUE);
		}

		@Override
		public void onNext(List<ByteBuffer> items) {
			if (result.isDone()) {
				return;
			}
			for (ByteBuffer item : items) {
				if ((long) buffer.size() + item.remaining() > maxBytes) {
					subscription.cancel();
					result.completeExceptionally(new ResponseTooLargeException());
					return;
				}
				byte[] chunk = new byte[item.remaining()];
				item.get(chunk);
				buffer.write(chunk, 0, chunk.length);
			}
		}

		@Override
		public void onError(Throwable throwable) {
			result.completeExceptionally(throwable);
		}

		@Override
		public void onComplete() {
			result.complete(buffer.toByteArray());
		}
	}

	private static void pause(Duration duration) {
		try {
			Thread.sleep(duration.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ProviderCallException("Provider retry was interrupted", e);
		}
	}

	private static final class ResponseTooLargeException extends IOException {
	}

}
