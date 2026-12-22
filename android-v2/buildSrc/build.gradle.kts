plugins {
  `java-gradle-plugin`
}

repositories { mavenCentral() }

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

gradlePlugin {
  plugins {
    create("icyDatastoreNative") {
      id = "icy.datastore-native"
      implementationClass = "com.icy.lyrics.buildlogic.DatastoreNativePlugin"
    }
  }
}

dependencies { testImplementation("junit:junit:4.13.2") }
