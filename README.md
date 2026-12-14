# Smart System for Advanced Book Searching

A hybrid book search engine that combines **local database retrieval** (keyword + semantic vector search) with **external API aggregation** (Google Books, Open Library, Amazon) and **generative AI** (Gemini) to deliver fast, accurate, and context-aware book search results — including support for natural-language queries, voice input, and image-based (vision) search.

This project was developed as a university thesis: _"Smart System for Advanced Book Searching."_

---

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [System Architecture](#system-architecture)
- [Tech Stack](#tech-stack)
- [Evaluation Results](#evaluation-results)
- [Prerequisites](#prerequisites)
- [Installation & Setup](#installation--setup)
  - [1. Clone the Repository](#1-clone-the-repository)
  - [2. Backend Setup (Spring Boot)](#2-backend-setup-spring-boot)
  - [3. Frontend Setup (React)](#3-frontend-setup-react)
- [Running the Application](#running-the-application)
- [Project Structure](#project-structure)
- [Known Limitations](#known-limitations)
- [Future Work](#future-work)

---

## Overview

Traditional book search platforms typically rely on simple keyword (`LIKE`-style) matching, which often fails to understand the real intent behind a user's query — especially when the query is informal, contains typos, or is phrased as natural language (e.g., _"what's the second Harry Potter book?"_).

**Smart System for Advanced Book Searching** addresses this by combining:

1. **AI-powered query understanding** — cleaning, correcting, and rewriting raw user input before it's searched.
2. **Dual-engine local retrieval** — keyword search (PostgreSQL Full-Text Search) and semantic search (vector embeddings + cosine similarity) running together.
3. **Asynchronous external aggregation** — querying Google Books and Open Library in parallel as a fallback/extension when local results are insufficient.
4. **Hybrid re-ranking** — merging and scoring results from all sources using a weighted combination algorithm.

The result is a search experience that is both fast (thanks to short-circuiting and caching) and accurate (thanks to hybrid lexical + semantic scoring).

---

## Key Features

- 🔍 **Smart Query Pre-processing** — Uses Gemini (via Few-Shot Prompting) to clean, expand, and rewrite complex or informal queries. Falls back to Regex-based cleaning for short queries to save latency and API cost.
- 🧠 **Hybrid Search Engine** — Combines PostgreSQL Full-Text Search (keyword) with vector similarity search (semantic) using a weighted scoring formula: `(α × Keyword Score) + ((1 − α) × Vector Score)`.
- ⚡ **Asynchronous External API Aggregation** — Calls Google Books and Open Library in parallel using Java `CompletableFuture`, with per-source timeouts and fail-safe fallback.
- 🚀 **Short-Circuit Optimization** — Skips external API calls entirely when local results are already strong (score ≥ 0.85 and ≥ 10 results), reducing unnecessary latency.
- 📷 **Vision Search** — Upload a photo of a book cover; Gemini 2.5 Flash extracts the title/author so it can be used as a search query.
- 📝 **AI-Powered Book Summarization** — Generates short, structured summaries for books using Gemini, with caching (`@Cacheable`) to avoid repeated API calls and a cover-image fallback when author metadata is missing.
- 🔐 **Authentication & Security** — JWT-based stateless authentication, BCrypt password hashing, role-based access control (USER/ADMIN), and CORS/CSRF protections.
- 💻 **Responsive React Frontend** — Handles multimodal input (text, voice, image) and displays results progressively as each external source responds.

---

## System Architecture

The backend follows a **Controller–Service–Repository** pattern.

**Search flow (simplified):**

```
User Query
   │
   ▼
[1] Query Pre-processing  → Gemini (Few-Shot Prompting) or Regex fallback
   │
   ▼
[2] Local Retrieval
   ├── Full-Text Search (tsvector / tsquery / ts_rank)
   └── Semantic Search (vector embeddings / cosine similarity)
   │
   ▼
[3] Short-Circuit Check
   ├── Strong local results? → Return immediately
   └── Weak local results?   → Continue to external search
   │
   ▼
[4] External Search (Google Books + Open Library, parallel, with timeouts)
   │
   ▼
[5] Hybrid Re-Ranking
   └── Weighted scoring + author boosting + lexical filters
   │
   ▼
Ranked Results → Frontend (React)
```

Amazon (Selenium) is a separate endpoint (`/books/search/amazon`) and is not part of the `searchFastSources` pipeline above.

**Core entities:** `User`, `Book` (includes vector `embedding` field, `vector(384)`), `SearchHistory`.

---

## Tech Stack

**Backend**

- Java 21 + Spring Boot 3.5
- PostgreSQL with the pgvector extension
- Langchain4j with a local ONNX embedding model (all-MiniLM-L6-v2, 384 dimensions)
- Gemini API (query rewriting, vision search, summarization)
- Selenium WebDriver (Amazon scraping)
- JWT (authentication) + BCrypt (password hashing)
- Maven (dependency management; `mvnw` wrapper included)

**Frontend**

- React + Vite (`frontend/smart-search`)
- Component-based architecture (`Login.jsx`, `Register.jsx`, `Home.jsx`, `BookDetail.jsx`, protected routes)

---

## Evaluation Results

The system was evaluated on a 45-query ground truth dataset spanning six query categories (special characters, ambiguous terms, standard topics, author+topic, version-specific, and edge cases), measured at cutoff K = 10:

| Metric            | Score  |
| ----------------- | ------ |
| Mean Precision@10 | 0.6567 |
| Mean Recall@10    | 0.5225 |
| Mean NDCG@10      | 0.7027 |
| MRR               | 0.7556 |

These results place the system in the "Good" performance range for standard Information Retrieval benchmarks — an MRR of 0.7556 means a relevant result typically appears within the top 1–2 positions. See [Known Limitations](#known-limitations) before interpreting these numbers.

### Reproducibility: Vector Index and Data Coverage

The semantic leg of retrieval uses cosine distance (`embedding <=> query_vector`) against a pgvector HNSW index. The application does **not** create this index (`spring.jpa.hibernate.ddl-auto` does not generate pgvector indexes), so it must be created manually on a fresh database:

```sql
CREATE INDEX books_embedding_hnsw_idx ON books USING hnsw (embedding vector_cosine_ops);
```

- Build parameters are pgvector defaults (no `WITH (...)` clause): `m = 16`, `ef_construction = 64`.
- The query-time `hnsw.ef_search` setting was left at its pgvector default (40); this value was not verified in the evaluation database.
- The planner uses this index for `ORDER BY embedding <=> ... LIMIT 30` (verified with `EXPLAIN ANALYZE` on the evaluation database; warm execution ≈ 2.5 ms for the top-30 semantic query).
- HNSW is an **approximate** nearest-neighbour index. Its results can differ slightly from an exact scan, so rebuilding the index can change semantic rankings.

**Data coverage:** only **62,984 of 104,466 books (~60%)** have an embedding in the evaluation database. Books without an embedding cannot be returned by the semantic leg, so semantic and hybrid scores reflect this subset. Full-text (keyword) search does not depend on embeddings.

---

## Prerequisites

| Requirement                        | Notes                                                                                                                                  |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| **JDK**                            | Java 21 (set in `pom.xml`)                                                                                                             |
| **Maven**                          | Optional — the included `mvnw` / `mvnw.cmd` wrapper downloads Maven on first use                                                       |
| **Node.js & npm**                  | For running the React frontend                                                                                                         |
| **PostgreSQL**                     | With the **pgvector** extension enabled (required to store and query vector embeddings)                                                |
| **Gemini API Key**                 | Required for query rewriting, vision search, and summarization. Get one from [Google AI Studio](https://aistudio.google.com/)         |
| **Chrome/Chromium + ChromeDriver** | Required only for the Selenium-based Amazon scraping endpoint                                                                          |

---

## Installation & Setup

### 1. Clone the Repository

```bash
git clone https://github.com/trankhoi-03/Smart-Search-System.git
cd Smart-Search-System
```

The repository contains the Spring Boot backend at the root (`src/`, `pom.xml`) and the React frontend in `frontend/smart-search/`.

### 2. Backend Setup (Spring Boot)

**Step 1 — Set up the PostgreSQL database:**

1. Create a database (the examples below use `smart_search`).
2. Enable the `pgvector` extension so the `Book.embedding` column can store vector data:

```sql
CREATE EXTENSION IF NOT EXISTS vector;
```

**Step 2 — Set the environment variables:**

The variable names below match [`src/main/resources/application.properties.example`](src/main/resources/application.properties.example). Set them in your shell or IDE run configuration. Do not commit real values.

| Variable                   | Purpose                                                                                     |
| -------------------------- | ------------------------------------------------------------------------------------------- |
| `DB_PASSWORD`              | PostgreSQL password                                                                         |
| `JWT_SECRET`               | Signing secret for JWT tokens; use a random value of at least 32 bytes (256 bits)           |
| `APP_CORS_ALLOWED_ORIGINS` | Comma-separated frontend origins, e.g. `http://localhost:5173`. Do not use `*`              |
| `GEMINI_API_KEY`           | Gemini API key (query rewriting, vision search, summarization)                              |
| `SERPER_API_KEY`           | Serper API key (image search)                                                               |
| `GOOGLE_SEARCH_ENGINE_ID`  | Google Programmable Search Engine ID (CX)                                                   |

**Step 3 — Create `src/main/resources/application.properties`:**

This file is git-ignored. Create it and reference the environment variables with `${...}` placeholders:

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/smart_search
spring.datasource.username=postgres
spring.datasource.password=${DB_PASSWORD}

spring.jpa.hibernate.ddl-auto=update

# Token lifetime in milliseconds (e.g. 86400000 = 24 hours)
jwt.secret=${JWT_SECRET}
jwt.expiration=86400000

app.cors.allowed-origins=${APP_CORS_ALLOWED_ORIGINS}

gemini.api.key=${GEMINI_API_KEY}
serper.api.key=${SERPER_API_KEY}
google.search.engine.id=${GOOGLE_SEARCH_ENGINE_ID}
```

**Step 4 — Build the project:**

```bash
./mvnw clean install        # Windows: mvnw.cmd clean install
```

### 3. Frontend Setup (React)

**Step 1 — Navigate to the frontend folder:**

```bash
cd frontend/smart-search
```

**Step 2 — Install dependencies:**

```bash
npm install
```

The frontend calls the backend at `http://localhost:8080`, which is hard-coded in its components.

---

### Book Dataset (planned move to a GitHub Release)

`src/main/resources/BooksDataset.csv` (~69 MB) is currently tracked in git. The planned change is to stop tracking it in the repository and publish it as a **GitHub Release asset** instead (no history rewrite; the blob remains in existing history):

1. Create a GitHub Release (e.g. `dataset-v1`) and upload `BooksDataset.csv` as an asset.
2. Remove the file from the tree (`git rm --cached` + `.gitignore` entry) in a separate commit.
3. Document the download in this README:

```bash
curl -L -o src/main/resources/BooksDataset.csv <RELEASE_ASSET_URL>
echo "<SHA256>  src/main/resources/BooksDataset.csv" | sha256sum -c -
```

The CSV is only read by `EmbeddingMigrationRunner` when `RUN_CSV_IMPORT=true`; a database that is already populated does not need the file.

> Status: **planned, not yet executed.** `<RELEASE_ASSET_URL>` and `<SHA256>` are placeholders until the asset is uploaded.

## Running the Application

**Run the backend** (from the repository root):

```bash
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

The backend listens on port `8080` (Spring Boot default).

**Run the frontend** (from `frontend/smart-search/`):

```bash
npm run dev
```

Open `http://localhost:5173` (Vite default) in your browser. This origin must be listed in `APP_CORS_ALLOWED_ORIGINS`.

---

## Project Structure

```
Smart-Search-System/
├── src/
│   ├── main/
│   │   ├── java/com/project/smartsearchsystem/
│   │   │   ├── controller/   # REST endpoints (Book, User, Recommendation, Vision, ImageSearch, Admin)
│   │   │   ├── service/      # Search orchestration, query rewriting, external APIs, vision, embeddings
│   │   │   ├── repository/   # Spring Data JPA repositories (PostgreSQL / pgvector access)
│   │   │   ├── entity/       # User, Book, SearchHistory, Role
│   │   │   ├── dto/          # Request/response objects and external API DTOs
│   │   │   ├── security/     # JWT provider/filter and Spring Security configuration
│   │   │   └── utils/        # BookUtils (keyword scoring, hybrid re-ranking), vector helpers
│   │   └── resources/
│   │       ├── application.properties.example   # Environment variable names (template)
│   │       └── BooksDataset.csv                 # Book dataset (~69 MB)
│   └── test/
│       ├── java/com/project/smartsearchsystem/  # Evaluation (SearchEvaluator) and dataset tooling
│       └── resources/                           # Ground truth and query set for evaluation
│
├── frontend/
│   └── smart-search/         # React + Vite application
│       ├── src/components/   # Login, Register, Home, BookDetail, AIChat, AdminDashboard, ...
│       └── package.json
│
├── pom.xml
├── mvnw / mvnw.cmd
└── README.md
```

---

## Known Limitations

- **Ground truth is pooled from the system's own output.** The relevance judgments were built from results the system returned, so the evaluation favours the system's own retrieval behaviour. Treat the metrics as comparative (between configurations of this system), not as absolute accuracy against an independent benchmark.
- **Amazon is not part of the evaluation.** The evaluated pipeline (`searchFastSources`) searches local data, Google Books, and Open Library only. The Amazon (Selenium) source is excluded from all reported numbers.
- **External APIs make results non-deterministic over time.** Query rewriting uses Gemini, and Google Books and Open Library return live data that changes. Re-running the evaluation can produce different numbers even with the same code and database.
- **Amazon scraping fragility** — Since Amazon has no public search API, data is collected via Selenium WebDriver scraping. If Amazon changes its page structure, this source may temporarily fail until the scraper is updated.
- **AI processing latency** — Complex queries that require Gemini-based rewriting may add roughly 1–2 seconds of latency compared to simple keyword queries.
- **Vector computation cost** — Generating embeddings is computationally expensive; without GPU acceleration, large-scale ingestion may be slow.

---

## Future Work

- Multi-language support for non-English queries and book metadata.
- Further optimization of vector embedding generation for larger datasets.
