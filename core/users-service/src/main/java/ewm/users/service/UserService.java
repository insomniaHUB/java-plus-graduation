package ewm.users.service;

import dto.UserShortDto;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import common.OffsetPageRequest;
import exception.ConflictException;
import exception.NotFoundException;
import ewm.users.dto.NewUserRequest;
import ewm.users.dto.UserDto;
import ewm.users.mapper.UserMapper;
import ewm.users.model.User;
import ewm.users.repository.UserRepository;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class UserService {
    private final UserRepository userRepository;
    private final UserMapper userMapper;

    public UserDto createUser(NewUserRequest userRequest) {
        isEmailUsed(userRequest.getEmail());
        User user = userMapper.toUserFromDto(userRequest);

        return userMapper.toUserDto(userRepository.save(user));
    }

    @Transactional(readOnly = true)
    public List<UserDto> getUsers(List<Long> ids, Integer from, Integer size) {
        Pageable pageRequest = new OffsetPageRequest(from, size);

        if (ids == null || ids.isEmpty()) {
            return userRepository.findAll(pageRequest).getContent().stream()
                    .map(userMapper::toUserDto)
                    .toList();
        } else {
            return userRepository.findByIdIn(ids, pageRequest).stream()
                    .map(userMapper::toUserDto)
                    .toList();
        }
    }

    public void deleteUser(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new NotFoundException("Пользователь не был найден");
        }
        userRepository.deleteById(userId);
    }

    private void isEmailUsed(String email) {
        User user = userRepository.findByEmail(email);

        if (user != null) {
            throw new ConflictException("Пользователь с такой почтой уже существует");
        }
    }

    @Transactional(readOnly = true)
    public UserShortDto getUserById(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException(
                        "Пользователь с id=" + userId + " не найден"
                ));

        return userMapper.toUserShortDto(user);
    }

    @Transactional(readOnly = true)
    public List<UserShortDto> getUsersByIds(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }

        List<Long> uniqueIds = userIds.stream()
                .distinct()
                .toList();

        Map<Long, User> usersById = userRepository.findAllById(uniqueIds)
                .stream()
                .collect(Collectors.toMap(
                        User::getId,
                        Function.identity()
                ));

        if (!usersById.keySet().containsAll(uniqueIds)) {
            throw new NotFoundException("Один или несколько пользователей не найдены");
        }

        return uniqueIds.stream()
                .map(usersById::get)
                .map(userMapper::toUserShortDto)
                .toList();
    }
}
