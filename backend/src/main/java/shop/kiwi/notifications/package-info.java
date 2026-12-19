/**
 * Обработчик outbox с SELECT FOR UPDATE SKIP LOCKED, арендой locked_until и повторными попытками.
 * Возможны повторные сообщения при сбое после отправки.
 */
package shop.kiwi.notifications;
