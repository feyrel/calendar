FROM httpd:2.4-alpine@sha256:32bd0639bcc4917ef1fd9363a1d9dd2dd9c498565118b062a10d51e43a5c3a24

RUN apk add --no-cache apr-util-dbm_gdbm

COPY httpd.conf /usr/local/apache2/conf/httpd.conf

RUN mkdir -p /var/lib/webdav /tmp/davlock \
    && htpasswd -cbB /usr/local/apache2/conf/webdav.htpasswd testuser testpass \
    && chown -R www-data:www-data /var/lib/webdav /tmp/davlock /usr/local/apache2/conf/webdav.htpasswd

USER www-data
EXPOSE 8080
CMD ["httpd-foreground"]
