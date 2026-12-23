FROM node:22-alpine
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY server.js fcm.js ./
ENV PORT=8080 USERS_FILE=/data/users.json
RUN mkdir -p /data
VOLUME /data
EXPOSE 8080
CMD ["node", "server.js"]
