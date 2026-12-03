FROM node:20-slim

WORKDIR /app
ENV NODE_ENV=production \
    PORT=8003 \
    DB_ENGINE=sqlite \
    SQLITE_PATH=/data/products.db

COPY package*.json ./
RUN npm install --omit=dev && npm cache clean --force

COPY src ./src
RUN mkdir -p /data

EXPOSE 8003
CMD ["node", "src/index.js"]
