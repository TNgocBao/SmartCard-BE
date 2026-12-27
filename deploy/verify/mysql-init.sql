-- Only mounted by compose.verify.yaml; never used by the application stack.
CREATE DATABASE kma_verify_business CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE kma_verify_sso CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
GRANT ALL PRIVILEGES ON kma_verify_business.* TO 'kma_verify'@'%';
GRANT ALL PRIVILEGES ON kma_verify_sso.* TO 'kma_verify'@'%';
