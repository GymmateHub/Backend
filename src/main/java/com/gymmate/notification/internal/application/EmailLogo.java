package com.gymmate.notification.internal.application;

import org.springframework.core.io.ClassPathResource;

/**
 * The GymMateHub logo for email headers, sent as an inline (CID) image: email clients don't
 * render SVG and Gmail blocks data: URIs, and an attachment needs no hosted URL. A template
 * opts in by referencing {@code src="cid:gymmatehub-logo"}. The PNG is the white Kettle Gm
 * lockup ({@code gymmatehub-lockup-white.svg} from the GymMateHub brand identity, as used in
 * the frontend and mobile repos) rendered at 2x (522x80) for a 261x40 header.
 */
public final class EmailLogo {

    public static final String CONTENT_ID = "gymmatehub-logo";
    public static final String CONTENT_TYPE = "image/png";
    public static final ClassPathResource IMAGE = new ClassPathResource("email/gymmatehub-logo.png");

    private EmailLogo() {
    }

    public static boolean isReferencedBy(String html) {
        return html.contains("cid:" + CONTENT_ID);
    }
}
