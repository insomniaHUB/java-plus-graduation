package ewm.comments.repository;

import ewm.comments.model.Comment;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class CommentQueryRepository {
    private final EntityManager entityManager;

    public List<Comment> find(List<Long> users, List<Long> events,
                              LocalDateTime start, LocalDateTime end, int from, int size) {
        CriteriaBuilder builder = entityManager.getCriteriaBuilder();
        CriteriaQuery<Comment> query = builder.createQuery(Comment.class);
        Root<Comment> comment = query.from(Comment.class);

        List<Predicate> filters = new ArrayList<>();
        if (users != null && !users.isEmpty()) {
            filters.add(comment.get("authorId").in(users));
        }
        if (events != null && !events.isEmpty()) {
            filters.add(comment.get("eventId").in(events));
        }
        if (start != null) {
            filters.add(builder.greaterThanOrEqualTo(comment.get("createdOn"), start));
        }
        if (end != null) {
            filters.add(builder.lessThanOrEqualTo(comment.get("createdOn"), end));
        }

        query.select(comment)
                .where(filters.toArray(Predicate[]::new))
                .orderBy(builder.desc(comment.get("createdOn")), builder.desc(comment.get("id")));
        return entityManager.createQuery(query)
                .setFirstResult(from)
                .setMaxResults(size)
                .getResultList();
    }
}