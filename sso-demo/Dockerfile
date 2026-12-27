FROM node:22-bookworm-slim
WORKDIR /app
COPY package.json server.js oidc.js ./
COPY public ./public
USER node
ENV DEMO_BIND_ADDRESS=0.0.0.0
EXPOSE 3001
CMD ["node", "server.js"]
