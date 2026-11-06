package app.suprsend.user.preference

import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus

/** An error that occurred during a preferences request. */
data class ResponseError(
    /** The type of error that occurred (e.g. unknown, validation, network) */
    val type: ErrorType? = null,

    /** A message describing the error */
    val message: String? = null
)

/** The API response carrying full preference data. */
data class PreferenceAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: PreferenceData? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: PreferenceData? = null) =
            PreferenceAPIResponse(ResponseStatus.SUCCESS, statusCode, body, null)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            PreferenceAPIResponse(ResponseStatus.ERROR, statusCode, null, error)
    }
}

/** The API response for a single preference category. */
data class CategoryAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: Category? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: Category? = null) =
            CategoryAPIResponse(ResponseStatus.SUCCESS, statusCode, body, null)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            CategoryAPIResponse(ResponseStatus.ERROR, statusCode, null, error)
    }
}

/** The API response for a page of preference categories. */
data class CategoriesAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: CategoriesData? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean = status == ResponseStatus.SUCCESS

    companion object {
        internal fun success(statusCode: Int? = null, body: CategoriesData? = null) =
            CategoriesAPIResponse(ResponseStatus.SUCCESS, statusCode, body, null)

        internal fun error(error: ResponseError?, statusCode: Int? = null) =
            CategoriesAPIResponse(ResponseStatus.ERROR, statusCode, null, error)
    }
}

internal fun validationError(message: String) = ResponseError(ErrorType.VALIDATION_ERROR, message)

internal fun missingParameter(name: String) = validationError("$name parameter is missing")
