FROM node:22-alpine AS build
WORKDIR /app
COPY package*.json ./
ARG NPM_REGISTRY
RUN npm ci --no-audit --no-fund ${NPM_REGISTRY:+--registry="$NPM_REGISTRY"}
COPY . .
RUN node --experimental-strip-types scripts/test-datasheet.mjs \
 && node --experimental-strip-types scripts/test-vision.mjs \
 && node --experimental-strip-types scripts/test-merge.mjs \
 && npm run build

FROM nginx:alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
