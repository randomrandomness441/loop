package com.example.app;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** A mock: there is no login, only the seeded users. */
@Service
class UserService {

    private final UserRepository users;

    UserService(UserRepository users) {
        this.users = users;
    }

    PageResponse<UserResponse> list(int page, int size) {
        return PageResponse.from(users.findAllByOrderById(PageRequest.of(page, size)).map(UserResponse::from));
    }

    /** Like requireUser, and also makes other requests of this user wait until our transaction ends. */
    void lockUser(long userId) {
        if (users.lockById(userId).isEmpty()) {
            throw userNotFound();
        }
    }

    /** Rejects an X-User-Id that is not one of our users. */
    void requireUser(long userId) {
        if (!users.existsById(userId)) {
            throw userNotFound();
        }
    }

    private static ResponseStatusException userNotFound() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "User not found");
    }
}
