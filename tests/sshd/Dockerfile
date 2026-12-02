# A BIG-IP stand-in for tests/live.groovy: current OpenSSH, the fixture /config tree, an admin
# user whose shell is bash (Terminal Access: Advanced Shell) and a tmshuser whose shell answers
# like tmsh (Terminal Access: tmsh). Build context: tests/ (see docker-compose.yml).
FROM alpine:3.20

RUN apk add --no-cache openssh bash \
    && ssh-keygen -A \
    && adduser -D -s /bin/bash admin \
    && echo 'admin:adminpw' | chpasswd

COPY sshd/tmsh /usr/local/bin/tmsh
RUN chmod 755 /usr/local/bin/tmsh \
    && echo /usr/local/bin/tmsh >> /etc/shells \
    && adduser -D -s /usr/local/bin/tmsh tmshuser \
    && echo 'tmshuser:tmshpw' | chpasswd

COPY fixtures/config /config
RUN chmod -R a+rX /config

EXPOSE 22
CMD ["/usr/sbin/sshd", "-D", "-e"]
