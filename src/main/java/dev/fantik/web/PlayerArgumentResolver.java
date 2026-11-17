package dev.fantik.web;

import java.time.Duration;
import java.util.UUID;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Игра без логина: игрок — это случайный UUID в долгоживущей cookie. Потерял cookie — начал
 * с чистого листа. На сервере об игроке нет ничего, кроме его забегов: сам визит ничего не пишет
 * в базу, поэтому поисковые роботы и проверки доступности хостинга её не засоряют.
 */
@Component
public class PlayerArgumentResolver implements HandlerMethodArgumentResolver {

	static final String COOKIE_NAME = "FANTIK_PLAYER";
	private static final String ISSUED_ATTRIBUTE = PlayerArgumentResolver.class.getName() + ".issued";

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return parameter.hasParameterAnnotation(CurrentPlayer.class) && parameter.getParameterType() == String.class;
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
		HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);

		String known = readCookie(request);
		if (known != null) {
			return known;
		}
		// В одном запросе игрок может понадобиться дважды (атрибут модели и сам обработчик):
		// новичку нельзя выдать два разных идентификатора
		Object issued = request == null ? null : request.getAttribute(ISSUED_ATTRIBUTE);
		if (issued instanceof String id) {
			return id;
		}
		String created = UUID.randomUUID().toString();
		if (request != null) {
			request.setAttribute(ISSUED_ATTRIBUTE, created);
		}
		if (response != null) {
			response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, created)
					.path("/")
					.httpOnly(true)
					.sameSite("Lax")
					.maxAge(Duration.ofDays(365))
					.build()
					.toString());
		}
		return created;
	}

	/** Идентификатор из cookie, если он похож на настоящий UUID (чужую строку в базу не пускаем). */
	private static String readCookie(HttpServletRequest request) {
		if (request == null || request.getCookies() == null) {
			return null;
		}
		for (Cookie cookie : request.getCookies()) {
			if (COOKIE_NAME.equals(cookie.getName())) {
				try {
					return UUID.fromString(cookie.getValue()).toString();
				}
				catch (IllegalArgumentException e) {
					return null;
				}
			}
		}
		return null;
	}
}
