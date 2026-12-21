package com.yofumoru.friendsreferral;

import org.springframework.boot.SpringApplication;

/** Optional IDEA launcher. Only the test classpath includes H2. */
public final class LocalDemo {
    public static void main(String[] args) {
        SpringApplication.run(FriendsReferralApplication.class,
                "--spring.profiles.active=demo",
                "--spring.datasource.url=jdbc:h2:mem:localdemo;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                        + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
                "--spring.datasource.username=sa", "--spring.datasource.password=");
    }
}
