package ewm.comments.repository;

import ewm.comments.model.Comment;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CommentRepository extends JpaRepository<Comment, Long> {
    Optional<Comment> findByIdAndAuthorId(Long id, Long authorId);

    List<Comment> findByEventIdOrderByCreatedOnDescIdDesc(Long eventId, Pageable pageable);
}
