package ru.nukedo.cards;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Offline groups of shop and amenity types from OpenStreetMap. */
final class CardCategories {
    private static final List<String> GROUPS = Arrays.asList("Без категории", "Продукты", "Кафе и рестораны",
            "Аптеки и здоровье", "Красота и уход", "Одежда и обувь", "Спорт и отдых", "Дом и ремонт",
            "Электроника", "Детские товары", "Авто и АЗС", "Книги и хобби", "Зоотовары", "Развлечения", "Другое");

    static List<String> options(String existing) {
        List<String> choices = new ArrayList<>(GROUPS);
        if (existing != null && !existing.isEmpty() && !choices.contains(existing)) choices.add(existing);
        return choices;
    }

    private CardCategories() {}
}
