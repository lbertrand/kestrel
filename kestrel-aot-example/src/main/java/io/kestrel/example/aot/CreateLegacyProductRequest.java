package io.kestrel.example.aot;

import io.kestrel.json.Json;

@Json
public class CreateLegacyProductRequest {
  private String name;
  private double price;

  public CreateLegacyProductRequest() {}

  public CreateLegacyProductRequest(String name, double price) {
    this.name = name;
    this.price = price;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public double getPrice() {
    return price;
  }

  public void setPrice(double price) {
    this.price = price;
  }

  @Override
  public String toString() {
    return "CreateLegacyProductRequest{" + "name='" + name + "'" + ", price=" + price + '}';
  }
}
