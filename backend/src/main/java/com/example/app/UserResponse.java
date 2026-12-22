package com.example.app;

record UserResponse(Long id, String name) {

    static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getName());
    }
}
