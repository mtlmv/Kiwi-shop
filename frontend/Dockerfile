FROM node:24-alpine AS build
WORKDIR /build
COPY package*.json ./
RUN npm ci
COPY . .
ARG VITE_MANAGER_USERNAME=Felacont
ENV VITE_MANAGER_USERNAME=$VITE_MANAGER_USERNAME
ENV VITE_DEMO_MODE=false
RUN npm run build
FROM nginx:stable-alpine
COPY --from=build /build/dist /usr/share/nginx/html
