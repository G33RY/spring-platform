package hu.gergoimre.platform.web.idempotency

/**
 * Marks an endpoint (method or, applied to a controller class, every endpoint in it) as
 * requiring the `Idempotency-Key` header. [IdempotencyKeyFilter] rejects a request with
 * `400` if the header is missing; without this annotation, a missing header simply means
 * the request is processed without idempotency protection.
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresIdempotencyKey
