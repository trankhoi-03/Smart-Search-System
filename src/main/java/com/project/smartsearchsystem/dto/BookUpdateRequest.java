package com.project.smartsearchsystem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class BookUpdateRequest implements ExternalBookSource {
    @NotBlank(message = "Book title is required")
    @Size(max = 500, message = "Book title must not exceed 500 characters")
    private String title;

    @Size(max = 500, message = "Author must not exceed 500 characters")
    private String author;

    @Size(max = 20000, message = "Description must not exceed 20000 characters")
    private String description;

    @Size(max = 32, message = "ISBN must not exceed 32 characters")
    private String isbn;

    @Size(max = 20, message = "Publication year must not exceed 20 characters")
    private String publicationYear;

    @Size(max = 2048, message = "Image URL must not exceed 2048 characters")
    private String imageUrl;

    @Size(max = 50, message = "Source must not exceed 50 characters")
    private String source;
}
