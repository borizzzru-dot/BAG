FROM node:22-alpine
WORKDIR /app
COPY package.json package-lock.json ./
RUN node -e 'require("node:sqlite")' && npm ci --omit=dev
COPY server.js fcm.js large-files.js klipy-provision.js pending-queue.js export-pending.js ./
ENV PORT=8080 USERS_FILE=/data/users.json
RUN mkdir -p /data
VOLUME /data
EXPOSE 8080
CMD ["node", "server.js"]
