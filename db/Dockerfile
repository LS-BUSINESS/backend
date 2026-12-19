# golang-migrate CLI + this project's plain SQL migrations
FROM migrate/migrate:v4.18.1

COPY migrations /migrations
COPY entrypoint.sh /usr/local/bin/migrate-entrypoint.sh
RUN chmod +x /usr/local/bin/migrate-entrypoint.sh \
    && addgroup -S migrate && adduser -S -G migrate migrate

USER migrate
ENTRYPOINT ["/usr/local/bin/migrate-entrypoint.sh"]
CMD ["up"]
