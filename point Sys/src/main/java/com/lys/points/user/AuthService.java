package com.lys.points.user;

import com.lys.points.account.AccountService;
import com.lys.points.account.PointAccount;
import com.lys.points.common.exception.BusinessException;
import com.lys.points.security.JwtService;
import com.lys.points.user.dto.AuthResponse;
import com.lys.points.user.dto.LoginRequest;
import com.lys.points.user.dto.RegisterRequest;
import com.lys.points.user.dto.UserProfileResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final AccountService accountService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw BusinessException.conflict("用户名已被占用");
        }
        User user = User.builder()
                .username(request.username())
                .password(passwordEncoder.encode(request.password()))
                .nickname(request.nickname() == null || request.nickname().isBlank()
                        ? request.username() : request.nickname())
                .role(Role.USER)
                .enabled(true)
                .build();
        user = userRepository.save(user);
        accountService.createAccountIfAbsent(user.getId());
        return buildAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByUsername(request.username())
                .orElseThrow(() -> new BadCredentialsException("用户名或密码错误"));
        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new BadCredentialsException("用户名或密码错误");
        }
        if (!user.isEnabled()) {
            throw BusinessException.forbidden("账号已被禁用");
        }
        return buildAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));
        PointAccount account = accountService.getAccount(userId);
        return new UserProfileResponse(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole().name(),
                account.getBalance(),
                account.getTotalEarned(),
                account.getTotalSpent()
        );
    }

    private AuthResponse buildAuthResponse(User user) {
        String token = jwtService.generateToken(user.getId(), user.getUsername(), user.getRole().name());
        return new AuthResponse(
                token,
                jwtService.getExpirationMs(),
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole().name()
        );
    }
}
