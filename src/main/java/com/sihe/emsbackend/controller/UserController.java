package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.UserRepository;
import com.sihe.emsbackend.service.UserService;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.dto.UserUpdateRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final UserRepository userRepository;

    public UserController(UserService userService, UserRepository userRepository) {
        this.userService = userService;
        this.userRepository = userRepository;
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@Valid @RequestBody User user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(userService.register(user));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateUser(
            @PathVariable Long id,
            @Valid @RequestBody UserUpdateRequest updatedUser,
            Authentication authentication
    ) {
        if (!canAccess(id, authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "access_denied"));
        }
        return userRepository.findById(id)
                .map(user -> {
                    user.setFirstName(updatedUser.firstName().trim());
                    user.setLastName(updatedUser.lastName().trim());
                    user.setNickname(updatedUser.nickname().trim());
                    user.setPhone(updatedUser.phone().trim());
                    user.setGender(updatedUser.gender().trim());
                    User savedUser = userRepository.save(user);
                    return ResponseEntity.ok(savedUser);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getUser(@PathVariable Long id, Authentication authentication) {
        if (!canAccess(id, authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "access_denied"));
        }
        return userRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    private boolean canAccess(Long id, Authentication authentication) {
        AuthenticatedPrincipal principal = (AuthenticatedPrincipal) authentication.getPrincipal();
        return "USER".equals(principal.getType()) && principal.getId().equals(id);
    }
}
