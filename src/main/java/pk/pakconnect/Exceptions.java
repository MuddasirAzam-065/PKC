package pk.pakconnect;

/*
 * EXCEPTIONS MODULE
 * The app's own exceptions. Their messages are written for the user and are shown on the
 * page (by the controllers and by GlobalExceptionHandler), never as a stack trace.
 */

/** A form field is blank or in the wrong format (email, phone, years, ...). */
class InvalidInputException extends Exception {
    private final String field;

    InvalidInputException(String field, String message) {
        super(message);
        this.field = field;
    }

    InvalidInputException(String field, String message, Throwable cause) {
        super(message, cause);
        this.field = field;
    }

    /** Name of the field that was wrong, e.g. "Email". */
    public String getField() {
        return field;
    }
}

/** Registering with an email or Bar Council ID that is already used. */
class DuplicateUserException extends Exception {
    DuplicateUserException(String message) {
        super(message);
    }
}

/** Wrong email or password, or logging in through the wrong portal. */
class AuthenticationException extends Exception {
    AuthenticationException(String message) {
        super(message);
    }
}

/** A page was asked for something that does not exist or belongs to someone else. */
class NotFoundException extends RuntimeException {
    NotFoundException(String message) {
        super(message);
    }
}

/** constitution_articles.csv could not be read or written. */
class DataFileException extends RuntimeException {
    DataFileException(String message, Throwable cause) {
        super(message, cause);
    }
}
