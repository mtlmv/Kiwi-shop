package shop.kiwi.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class SessionAuthenticationFilter extends OncePerRequestFilter {
  private final JdbcTemplate db;

  public SessionAuthenticationFilter(JdbcTemplate db) {
    this.db = db;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String bearer = request.getHeader("Authorization");
    if (bearer != null && bearer.startsWith("Bearer ")) {
      String token = bearer.substring(7);
      if (token.matches("[0-9a-f]{64}")) {
        try {
          byte[] hash = MessageDigest.getInstance("SHA-256").digest(HexFormat.of().parseHex(token));
          List<Long> users =
              db.query(
                  "SELECT user_id FROM auth_sessions WHERE token_hash=? AND expires_at>now()",
                  (rs, n) -> rs.getLong(1),
                  hash);
          if (!users.isEmpty())
            SecurityContextHolder.getContext()
                .setAuthentication(
                    new UsernamePasswordAuthenticationToken(users.getFirst(), null, List.of()));
        } catch (Exception ignored) {
          SecurityContextHolder.clearContext();
        }
      }
    }
    chain.doFilter(request, response);
  }
}
