FROM node:20-alpine
WORKDIR /app
# Copy only package.json to avoid reusing a potentially stale lockfile that could pin devkit 17.x
COPY package.json ./
RUN npm install --no-audit --no-fund || true
COPY . .
EXPOSE 4200
# In Docker, use proxy to http://backend:8080 inside the Compose network
# Suppress Node deprecation warnings (e.g., util._extend) inside container
ENV NODE_OPTIONS=--no-deprecation
CMD ["npm","run","start:docker"]
