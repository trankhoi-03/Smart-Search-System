package com.project.smartsearchsystem.service;


import com.project.smartsearchsystem.dto.GoogleBookDto;
import com.project.smartsearchsystem.utils.BookUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Service
@Transactional
public class GoogleBookServiceImpl implements GoogleBookService {
    private static final Logger log = LoggerFactory.getLogger(GoogleBookServiceImpl.class);
    private final RestTemplate restTemplate = new RestTemplate();
    @Autowired
    private ExternalResponseCache externalCache;
    /** Optional. Read from the GOOGLE_BOOKS_API_KEY environment variable; empty means no key is sent. */
    @Value("${GOOGLE_BOOKS_API_KEY:}")
    private String apiKey;
    private static final String GOOGLE_BOOKS_API = "https://www.googleapis.com/books/v1/volumes?q=";

    private boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    /**
     * Sends liveUrl (which carries the key when one is configured) and caches by requestUrl (never the key).
     * Without a key this is exactly the previous call. With a key, RestTemplate failure messages echo the
     * URL, so they are replaced by a redacted failure with the same event detail.
     */
    private ResponseEntity<String> callGoogle(String requestUrl, String liveUrl) {
        if (liveUrl.equals(requestUrl)) {
            return externalCache.get("google", restTemplate, requestUrl);
        }
        try {
            return externalCache.get("google", restTemplate, liveUrl, requestUrl);
        } catch (RestClientException e) {
            throw ExternalSourceEvents.redact(e);
        }
    }

    @Override
    public List<GoogleBookDto> searchGoogleBooks(String query) {
        List<GoogleBookDto> results = new ArrayList<>();

        try {
            String cleaned = query.replaceAll("[^a-zA-Z0-9\\s]", "");
            String modifiedQuery = URLEncoder.encode(cleaned, StandardCharsets.UTF_8);
            String requestUrl = GOOGLE_BOOKS_API + modifiedQuery.replace(" ", "+") + "&maxResults=10";

            String liveUrl = hasApiKey() ? requestUrl + "&key=" + URLEncoder.encode(apiKey.trim(), StandardCharsets.UTF_8) : requestUrl;

            log.debug("Google Books request prepared");

            ResponseEntity<String> response = callGoogle(requestUrl, liveUrl);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                ExternalSourceEvents.record("google", "http", "HTTP " + response.getStatusCode().value());
                return List.of();
            }

            JSONObject json = new JSONObject(response.getBody());
            int totalItems = json.optInt("totalItems", -1);
            JSONArray items = json.optJSONArray("items");
            log.debug("Google Books response received: totalItems={}, itemCount={}", totalItems, items != null ? items.length() : 0);

            if (items == null || items.isEmpty()) {
                return List.of();
            }

            for (int i = 0; i < items.length(); i++) {
                try {
                    JSONObject item = items.getJSONObject(i);
                    JSONObject volumeInfo = item.optJSONObject("volumeInfo");
                    if (volumeInfo == null) continue;

                    String title = volumeInfo.optString("title", "N/A");

                    JSONArray authorsArray = volumeInfo.optJSONArray("authors");
                    String author = BookUtils.extractAuthors(authorsArray);

                    // Description - ALL safe now (no more .getString())
                    String description = volumeInfo.optString("description", "");
                    if (description.isEmpty() && item.has("searchInfo")) {
                        JSONObject searchInfo = item.optJSONObject("searchInfo");
                        if (searchInfo != null) {
                            description = searchInfo.optString("textSnippet", "");
                        }
                    }
                    if (!description.isEmpty()) {
                        description = description.replaceAll("<[^>]*>", "");
                    } else {
                        description = "No description available.";
                    }

                    // ISBN
                    String isbn = "Unknown";
                    JSONArray isbnArray = volumeInfo.optJSONArray("industryIdentifiers");
                    if (isbnArray != null && !isbnArray.isEmpty()) {
                        for (int isbnIndex = 0; isbnIndex < isbnArray.length(); isbnIndex++) {
                            JSONObject isbnItem = isbnArray.getJSONObject(isbnIndex);
                            if ("ISBN_10".equals(isbnItem.optString("type"))) {
                                isbn = isbnItem.optString("identifier", "N/A");
                                break;
                            }
                        }
                    }

                    // Image
                    String imageUrl = null;
                    JSONObject imageLinks = volumeInfo.optJSONObject("imageLinks");
                    if (imageLinks != null) {
                        imageUrl = imageLinks.optString("thumbnail", null);
                    }

                    GoogleBookDto dto = new GoogleBookDto(title, author, isbn, imageUrl, description);

                    results.add(dto);

                    log.debug("Google Books item added");

                } catch (Exception e) {
                    log.warn("Skipping invalid Google Books item at index={}", i, e);
                }
            }
            return results;

        } catch (Exception e) {
            log.warn("Google Books search failed completely", e);
            ExternalSourceEvents.record("google", e);
            return results;        // ← return partial results instead of empty
        }
    }
}
