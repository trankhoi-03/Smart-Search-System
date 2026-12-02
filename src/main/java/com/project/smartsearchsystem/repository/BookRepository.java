package com.project.smartsearchsystem.repository;

import com.project.smartsearchsystem.entity.Book;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.postgresql.util.PGobject;


import java.util.List;
import java.util.Optional;

public interface BookRepository extends JpaRepository<Book, Integer> {

    Book findBookByTitle(String title);

    Optional<Book> findBookByTitleAndAuthor(String title, String author);

    // Trong BookRepository.java
    List<Book> findByTitleContainingIgnoreCase(String keyword);

    @Query(value = """
        SELECT *, 
               ts_rank(
                setweight(to_tsvector('english', coalesce(title, '')), 'A') ||
                setweight(to_tsvector('english', coalesce(description, '')), 'B'),
                plainto_tsquery('english', :query)
               ) AS rank
        FROM books 
        WHERE 
            (setweight(to_tsvector('english', coalesce(title, '')), 'A') ||
             setweight(to_tsvector('english', coalesce(description, '')), 'B'))
            @@ plainto_tsquery('english', :query)
        ORDER BY rank DESC
    """, nativeQuery = true)
    List<Book> searchBooksByFullText(@Param("query") String query);

    List<Book> findBooksByAuthor(String author);

    List<Book> findBooksByTitleAndAuthor(String title, String author);

    @Query(value = """
    SELECT *, embedding <=> cast(?1 as vector) AS distance
    FROM books 
    WHERE embedding IS NOT NULL 
    ORDER BY distance ASC 
    LIMIT 30
    """, nativeQuery = true)
    List<Object[]> findSemanticMatches(String queryVector);

    Page<Book> findByEmbeddingIsNull(Pageable pageable);
}
