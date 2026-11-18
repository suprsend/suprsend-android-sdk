package app.suprsend.user.preference

import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus

/** An error from a preferences request. */
data class ResponseError(
    /** Error type, e.g. validation or network. */
    val type: ErrorType? = null,
    /** Error message. */
    val message: String? = null
)

/** Response carrying full preference data. */
data class PreferenceAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: PreferenceData? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: PreferenceData? = null) =
            PreferenceAPIResponse(ResponseStatus.SUCCESS, statusCode, body)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            PreferenceAPIResponse(ResponseStatus.ERROR, statusCode, error = error)

        internal fun failure(e: Exception) = error(unexpectedError(e))
    }
}

/** Response for a single category. */
data class CategoryAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: Category? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: Category? = null) =
            CategoryAPIResponse(ResponseStatus.SUCCESS, statusCode, body)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            CategoryAPIResponse(ResponseStatus.ERROR, statusCode, error = error)

        internal fun failure(e: Exception) = error(unexpectedError(e))
    }
}

/** Response for a page of categories. */
data class CategoriesAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: CategoriesData? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: CategoriesData? = null) =
            CategoriesAPIResponse(ResponseStatus.SUCCESS, statusCode, body)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            CategoriesAPIResponse(ResponseStatus.ERROR, statusCode, error = error)

        internal fun failure(e: Exception) = error(unexpectedError(e))
    }
}

internal fun validationError(message: String) = ResponseError(ErrorType.VALIDATION_ERROR, message)

internal fun missingParameter(name: String) = validationError("$name parameter is missing")

internal fun unexpectedError(e: Exception) = ResponseError(ErrorType.UNKNOWN_ERROR, e.message ?: e.javaClass.simpleName)
